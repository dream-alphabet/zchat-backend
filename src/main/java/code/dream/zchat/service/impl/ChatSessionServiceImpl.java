package code.dream.zchat.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import code.dream.zchat.collector.ChatMessageMetricsCollector;
import code.dream.zchat.entity.enums.*;
import code.dream.zchat.entity.po.*;
import code.dream.zchat.entity.req.chat.SendMsgReq;
import code.dream.zchat.entity.res.chat.ChatMessageRes;
import code.dream.zchat.entity.res.chat.ChatSessionRes;
import code.dream.zchat.exception.AppException;
import code.dream.zchat.mapper.*;
import code.dream.zchat.service.ChatFileService;
import code.dream.zchat.service.IChatSessionService;
import code.dream.zchat.service.ai.IAiRobotService;
import code.dream.zchat.utils.FileTools;
import code.dream.zchat.utils.RedisUtils;
import code.dream.zchat.utils.StringTools;
import code.dream.zchat.utils.TransactionUtils;
import code.dream.zchat.utils.UserContextUtils;
import code.dream.zchat.websocket.utils.ChannelContextUtils;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.util.Collections;
import java.util.List;

import static code.dream.zchat.constants.Constants.MESSAGE_FOLDER;
import static code.dream.zchat.constants.Constants.ROBOT_NICKNAME;
import static code.dream.zchat.constants.Constants.ROBOT_USER_ID;

/**
 * <p>
 * 会话表 服务实现类
 * </p>
 *
 * @author dream
 * @since 2026-02-25
 */
@Service
@RequiredArgsConstructor
public class ChatSessionServiceImpl extends ServiceImpl<ChatSessionMapper, ChatSession> implements IChatSessionService {
    private final ChatSessionUserMapper chatSessionUserMapper;
    private final UserContactMapper userContactMapper;
    private final ChatMessageMapper chatMessageMapper;
    private final ChatFileService chatFileService;
    private final ChannelContextUtils channelContextUtils;
    private final UserMapper userMapper;
    private final GroupMapper groupMapper;
    private final ChatSessionMapper chatSessionMapper;
    private final ChatMessageMetricsCollector chatMessageMetricsCollector;
    private final RedisUtils redisUtils;
    private final ObjectProvider<IAiRobotService> aiRobotServiceProvider;
    private final TransactionTemplate transactionTemplate;
    // 语音消息只允许常见音频扩展名且限制体积（60 秒 64kbps 约 480KB，留足余量）
    // shortcut: 语音时长仍信任客户端 data.duration，未解析音频头；需要更强防滥用时再在服务端解析时长
    private static final long VOICE_MAX_SIZE = 5 * 1024 * 1024L;
    private static final java.util.Set<String> VOICE_EXTS =
            java.util.Set.of(".m4a", ".aac", ".mp3", ".wav", ".ogg", ".amr");

    @Override
    public List<ChatSessionRes> getSessionList() {
        // 当前用户
        User currUser = UserContextUtils.getUser();
        return chatSessionUserMapper.getSessionList(currUser.getUserId());
    }

    @Override
    public ChatMessageRes sendMessage(SendMsgReq sendMsgReq, String senderUserId) {
        // 文件消息先完成好友/会话/群状态等轻量校验，避免非法请求也先落盘大文件
        if (isUploadMessageType(sendMsgReq.getMessageType())) {
            validateMessageTarget(sendMsgReq, senderUserId, true);
        }
        // 大文件在数据库事务外落临时文件并算哈希，避免慢文件 IO 占用数据库连接
        ChatFileService.PreparedFile preparedFile = prepareFileMessage(sendMsgReq);
        try {
            return transactionTemplate.execute(status -> doSendMessage(sendMsgReq, senderUserId, preparedFile));
        } finally {
            chatFileService.discard(preparedFile);
        }
    }

    private boolean isUploadMessageType(Integer messageType) {
        MessageTypeEnum messageTypeEnum = MessageTypeEnum.getByType(messageType);
        return messageTypeEnum == MessageTypeEnum.FILE || messageTypeEnum == MessageTypeEnum.VOICE;
    }

    private record MessageCheck(UserContactTypeEnum contactTypeEnum, MessageTypeEnum messageTypeEnum,
                                String messageContent, String contactId, UserContact userContact,
                                String sessionId) {
    }

    // 消息目标与内容校验：事务内执行，文件消息会在上传预处理前再执行一次
    // lookupTarget=false 用于 RTC 信令：只做参数校验，跳过好友/会话查询（通话锁校验已覆盖关系，避免每条候选重复查库）
    private MessageCheck validateMessageTarget(SendMsgReq sendMsgReq, String senderUserId, boolean lookupTarget) {
        Integer contactType = sendMsgReq.getContactType();
        UserContactTypeEnum contactTypeEnum = UserContactTypeEnum.getByType(contactType);
        if (contactTypeEnum == null) {
            throw new AppException("联系人类型无效");
        }
        Integer messageType = sendMsgReq.getMessageType();
        MessageTypeEnum messageTypeEnum = MessageTypeEnum.getByType(messageType);
        if (messageTypeEnum == null) {
            throw new AppException("消息类型无效");
        }
        String messageContent = sendMsgReq.getMessageContent();
        if (messageContent == null) {
            throw new AppException("消息内容不能为空");
        }
        // RTC 信令包含完整 SDP，允许更大上限；其余消息仍受 chat_message.message_content varchar(2000) 限制
        if (messageTypeEnum == MessageTypeEnum.RTC_SIGNAL) {
            if (messageContent.length() > 64 * 1024) {
                throw new AppException("信令内容过长");
            }
        } else if (messageContent.length() > 2000) {
            throw new AppException("消息内容不能超过2000字");
        }
        String contactId = sendMsgReq.getContactId();
        // 校验 contactType 与 contactId 前缀/联系人类型一致，防止类型错配导致 NPE 或写错数据
        if (UserContactTypeEnum.getByPrefix(contactId) != contactTypeEnum) {
            throw new AppException("联系人类型无效");
        }
        if (!lookupTarget) {
            return new MessageCheck(contactTypeEnum, messageTypeEnum, messageContent, contactId, null, null);
        }
        // 判断当前用户和联系人是否是好友关系
        UserContact userContact = userContactMapper.findByUserIdAndContactId(senderUserId, contactId);
        if (userContact == null || !UserContactStatusEnum.FRIEND.getStatus().equals(userContact.getStatus())) {
            throw new AppException("您与对方不是好友关系");
        }
        if (!contactTypeEnum.getType().equals(userContact.getContactType())) {
            throw new AppException("联系人类型无效");
        }
        // 查询会话
        LambdaQueryWrapper<ChatSessionUser> queryWrapper = new LambdaQueryWrapper<>();
        queryWrapper.eq(ChatSessionUser::getUserId, senderUserId);
        queryWrapper.eq(ChatSessionUser::getContactId, contactId);
        ChatSessionUser chatSessionUser = chatSessionUserMapper.selectOne(queryWrapper);
        if (chatSessionUser == null) {
            throw new AppException("会话不存在");
        }
        // 如果是群聊, 检查是否已解散
        if (contactTypeEnum == UserContactTypeEnum.GROUP) {
            Group group = groupMapper.selectById(contactId);
            if (group == null) {
                throw new AppException("群聊不存在");
            }
            if (!GroupStatusEnum.NORMAL.getStatus().equals(group.getStatus())) {
                throw new AppException("群聊状态异常");
            }
        }
        return new MessageCheck(contactTypeEnum, messageTypeEnum, messageContent, contactId,
                userContact, chatSessionUser.getSessionId());
    }

    private ChatMessageRes doSendMessage(SendMsgReq sendMsgReq, String senderUserId,
                                         ChatFileService.PreparedFile preparedFile) {
        boolean isRtcSignal = MessageTypeEnum.getByType(sendMsgReq.getMessageType()) == MessageTypeEnum.RTC_SIGNAL;
        MessageCheck check = validateMessageTarget(sendMsgReq, senderUserId, !isRtcSignal);
        UserContactTypeEnum contactTypeEnum = check.contactTypeEnum();
        MessageTypeEnum messageTypeEnum = check.messageTypeEnum();
        String messageContent = check.messageContent();
        String contactId = check.contactId();
        UserContact userContact = check.userContact();
        Integer contactType = sendMsgReq.getContactType();
        Integer messageType = sendMsgReq.getMessageType();
        // RTC 信令只能由当前成对通话锁的双方在单聊会话中发送，会话 id 以通话锁为准（不依赖会话 id 生成规则）
        String sessionId = messageTypeEnum == MessageTypeEnum.RTC_SIGNAL
                ? requireRtcSessionId(senderUserId, contactId, contactTypeEnum)
                : check.sessionId();
        // 如果是音视频通话
        if (messageTypeEnum == MessageTypeEnum.VIDEO_CALL || messageTypeEnum == MessageTypeEnum.VOICE_CALL) {
            if (contactTypeEnum != UserContactTypeEnum.USER) {
                throw new AppException("目前仅支持好友间音视频通话");
            }
            if (redisUtils.getHeartbeat(contactId) == null) {
                throw new AppException("对方不在线");
            }
            // 尝试给通话双方加锁，加锁失败说明正在通话
            if (!redisUtils.tryRtcLock(senderUserId, sessionId, contactId)) {
                throw new AppException("对方忙");
            }
            if (!redisUtils.tryRtcLock(contactId, sessionId, senderUserId)) {
                // 因为对方正在通话，无法建立连接，释放刚刚获取的呼叫方锁
                redisUtils.rtcUnlock(senderUserId);
                throw new AppException("对方忙");
            }
            // 后续校验或数据库写入失败回滚时释放双方通话锁，避免把双方锁到 TTL 过期
            releaseRtcLocksOnRollback(senderUserId, contactId);
        }
        // RTC 信令不落库也不需要接收方备注；只在普通消息时查接收方设置的反向联系人
        UserContact contact = isRtcSignal ? null
                : userContactMapper.findByUserIdAndContactId(contactId, senderUserId);
        // 插入消息
        long now = System.currentTimeMillis();
        ChatMessage chatMessage = new ChatMessage();
        chatMessage.setSessionId(sessionId);
        chatMessage.setMessageType(messageType);
        chatMessage.setMessageContent(messageContent);
        chatMessage.setContactId(contactId);
        chatMessage.setContactType(contactType);
        String data = sendMsgReq.getData();
        if (!StringTools.isEmpty(data)) {
            // 所有消息类型统一限制附加数据大小，防止超大 JSON 打满内存/数据库
            if (data.length() > 1024 * 1024) {
                throw new AppException("消息附加数据过大");
            }
            if (!JSONUtil.isTypeJSON(data)) {
                throw new AppException("消息附加数据无效");
            }
            chatMessage.setData(data);
        }
        // 语音消息校验时长(1~60秒)
        if (MessageTypeEnum.VOICE == messageTypeEnum) {
            Integer duration = null;
            try {
                if (!StringTools.isEmpty(data)) {
                    duration = JSONUtil.parseObj(data).getInt("duration");
                }
            } catch (Exception e) {
                throw new AppException("语音时长无效");
            }
            if (duration == null || duration < 1 || duration > 60) {
                throw new AppException("语音时长无效");
            }
        }
        // 聊天记录快照里校验通过的文件 id，插入消息后写入关系表供文件鉴权索引查询
        java.util.Set<Integer> recordFileIds = Collections.emptySet();
        // 聊天记录消息校验快照(1~100条)，并校验快照中的每个文件确实在当前用户可访问的会话里
        if (MessageTypeEnum.CHAT_RECORD == messageTypeEnum) {
            try {
                if (StringTools.isEmpty(data)) {
                    throw new AppException("聊天记录无效");
                }
                if (data.length() > 1024 * 1024) {
                    throw new AppException("聊天记录无效");
                }
                JSONObject snapshot = JSONUtil.parseObj(data);
                var messages = snapshot.getJSONArray("messages");
                if (messages == null || messages.isEmpty() || messages.size() > 100) {
                    throw new AppException("聊天记录无效");
                }
                java.util.Set<Integer> fileIds = new java.util.HashSet<>();
                for (int i = 0; i < messages.size(); i++) {
                    JSONObject item = messages.getJSONObject(i);
                    if (item == null) {
                        throw new AppException("聊天记录无效");
                    }
                    if (item.get("fileId") != null) {
                        Integer fileId = item.getInt("fileId");
                        if (fileId == null) {
                            throw new AppException("聊天记录无效");
                        }
                        fileIds.add(fileId);
                    }
                }
                // 一次查询校验全部 fileId，避免合并转发时逐个文件查库
                if (!fileIds.isEmpty()) {
                    java.util.Set<Integer> accessible = new java.util.HashSet<>(
                            chatMessageMapper.selectDirectAccessibleFileIds(fileIds, senderUserId));
                    if (!accessible.containsAll(fileIds)) {
                        throw new AppException("聊天记录无效");
                    }
                }
                // 服务端校验通过后打标，文件鉴权只信任带标记的快照，防止伪造 fileId 越权读取
                snapshot.set("fileAccessVerified", 1);
                chatMessage.setData(snapshot.toString());
                recordFileIds = fileIds;
            } catch (AppException e) {
                throw e;
            } catch (Exception e) {
                throw new AppException("聊天记录无效");
            }
        }
        // 系统通知不能设置发送方id
        if (messageTypeEnum != MessageTypeEnum.SYSTEM_NOTICE) {
            chatMessage.setSendUserId(senderUserId);
        }
        chatMessage.setSendTime(now);
        // 如果是文件消息/语音消息
        if (MessageTypeEnum.FILE == messageTypeEnum || MessageTypeEnum.VOICE == messageTypeEnum) {
            fillFileMessage(chatMessage, preparedFile);
        }
        chatMessage.setStatus(MessageStatusEnum.SENT.getStatus());
        // 优先复用当前请求上下文里的用户，避免重复查库
        User sender = null;
        User contextUser = UserContextUtils.getUser();
        if (contextUser != null && senderUserId.equals(contextUser.getUserId())) {
            sender = contextUser;
        }
        if (sender == null && ROBOT_USER_ID.equals(senderUserId)) {
            // 机器人用户没有数据库记录，用固定昵称构造发送方
            sender = new User();
            sender.setUserId(ROBOT_USER_ID);
            sender.setNickname(ROBOT_NICKNAME);
        }
        if (sender == null) {
            sender = userMapper.selectById(senderUserId);
        }
        // 是否为挂断信令（用于挂断后将通话状态推送给挂断方自己）
        boolean isCallEndSignal = false;
        // 发送方昵称(为空说明是机器人)
        String senderNickname = sender == null ? ROBOT_NICKNAME : sender.getNickname();
        // 如果是webrtc信令消息，不需要插入到数据库
        if (messageTypeEnum != MessageTypeEnum.RTC_SIGNAL) {
            chatMessageMapper.insert(chatMessage);
            for (Integer recordFileId : recordFileIds) {
                chatMessageMapper.insertRecordFile(chatMessage.getMessageId(), recordFileId);
            }
            // 更新lastMessage和lastReceiveTime
            String lastMessage = messageContent;
            // 系统通知群聊不需要表示谁说的
            if (messageTypeEnum != MessageTypeEnum.SYSTEM_NOTICE) {
                if (!StringTools.isEmpty(userContact.getGroupNickname())) {
                    senderNickname = userContact.getGroupNickname();
                }
                lastMessage = (contactTypeEnum == UserContactTypeEnum.GROUP ? senderNickname + ": " : "") + lastMessage;
            }
            if (lastMessage != null && lastMessage.length() > 2000) {
                lastMessage = lastMessage.substring(0, 2000);
            }
            // 如果是用户发送的消息，收集对应指标
            if (chatMessage.getSendUserId() != null) {
                chatMessageMetricsCollector.recordChatMessage(chatMessage);
            }
            LambdaUpdateWrapper<ChatSession> updateWrapper = new LambdaUpdateWrapper<>();
            updateWrapper.eq(ChatSession::getSessionId, sessionId);
            updateWrapper.set(ChatSession::getLastMessage, lastMessage);
            updateWrapper.set(ChatSession::getLastReceiveTime, now);
            chatSessionMapper.update(updateWrapper);
        } else {
            isCallEndSignal = handleRtcSignal(chatMessage, senderUserId, contactId, sessionId, messageContent);
        }
        ChatMessageRes res = BeanUtil.copyProperties(chatMessage, ChatMessageRes.class);
        res.setSendUserNickname(senderNickname);
        // 如果是群聊，需要把sendUserNickname设置为groupNickname
        if (contactTypeEnum == UserContactTypeEnum.GROUP && userContact != null
                && !StringTools.isEmpty(userContact.getGroupNickname())) {
            res.setSendUserNickname(userContact.getGroupNickname());
        }
        // 如果是私聊，需要把sendUserNickname设置为备注(接收方设置发送方的备注)
        if (contactTypeEnum == UserContactTypeEnum.USER && contact != null) {
            if (!StringTools.isEmpty(contact.getRemark())) {
                res.setSendUserNickname(contact.getRemark());
            }
        }
        // 事务提交后再推送和触发 AI，避免回滚后客户端已收到消息
        boolean finalIsCallEndSignal = isCallEndSignal;
        TransactionUtils.afterCommit(() -> {
            // 挂断信令额外推送给挂断方自己，用于实时更新挂断方聊天页的通话状态
            if (finalIsCallEndSignal && !StringTools.isEmpty(res.getData())) {
                channelContextUtils.sendChatMessageToUser(res, senderUserId);
            }
            channelContextUtils.sendChatMessage(res);
            dispatchRobotReply(contactTypeEnum, contactId, senderUserId, sessionId,
                    messageTypeEnum, messageType, chatMessage, messageContent);
        });
        return res;
    }

    // 事务未提交成功(校验失败/回滚)时释放通话锁
    private void releaseRtcLocksOnRollback(String senderUserId, String contactId) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    if (status != STATUS_COMMITTED) {
                        redisUtils.rtcUnlock(senderUserId);
                        redisUtils.rtcUnlock(contactId);
                    }
                }
            });
        }
    }

    // 事务外预处理文件/语音消息：校验并落临时文件、算哈希
    private ChatFileService.PreparedFile prepareFileMessage(SendMsgReq sendMsgReq) {
        MessageTypeEnum messageTypeEnum = MessageTypeEnum.getByType(sendMsgReq.getMessageType());
        if (messageTypeEnum != MessageTypeEnum.FILE && messageTypeEnum != MessageTypeEnum.VOICE) {
            return null;
        }
        MultipartFile file = sendMsgReq.getFile();
        if (file == null) {
            throw new AppException("文件为空");
        }
        if (file.getOriginalFilename() == null) {
            throw new AppException("文件名为空");
        }
        String filename = FileTools.sanitizeFileName(file.getOriginalFilename(), 200);
        if (messageTypeEnum == MessageTypeEnum.VOICE) {
            String lowerName = filename.toLowerCase(java.util.Locale.ROOT);
            if (VOICE_EXTS.stream().noneMatch(lowerName::endsWith)) {
                throw new AppException("语音文件格式不支持");
            }
            if (file.getSize() > VOICE_MAX_SIZE) {
                throw new AppException("语音文件不能大于5MB");
            }
        }
        FileTypeEnum fileType = FileTypeEnum.getByExt(filename);
        FileTools.validateFileSize(fileType, file.getSize());
        return chatFileService.prepare(file, fileType, MESSAGE_FOLDER);
    }

    // 文件/语音消息：按哈希去重落库并移动已预处理的临时文件
    private void fillFileMessage(ChatMessage chatMessage, ChatFileService.PreparedFile preparedFile) {
        if (preparedFile == null) {
            throw new AppException("文件为空");
        }
        String filename = FileTools.sanitizeFileName(preparedFile.originalFilename(), 200);
        ChatFile chatFile = chatFileService.savePrepared(preparedFile);
        chatMessage.setFileId(chatFile.getId());
        chatMessage.setFileName(filename);
        chatMessage.setFileType(preparedFile.fileType().getType());
        chatMessage.setFileSize(preparedFile.fileSize());
    }

    // 发给机器人的消息触发ai回复(文本/图片/文件/语音), 异步处理
    // 注意: triggerReply的contactId传的是发送方用户id(回复的接收方), 不是机器人id
    private void dispatchRobotReply(UserContactTypeEnum contactTypeEnum, String contactId, String senderUserId,
                                    String sessionId, MessageTypeEnum messageTypeEnum, Integer messageType,
                                    ChatMessage chatMessage, String messageContent) {
        if (contactTypeEnum == UserContactTypeEnum.USER && ROBOT_USER_ID.equals(contactId)
                && (messageTypeEnum == MessageTypeEnum.TEXT || messageTypeEnum == MessageTypeEnum.FILE
                        || messageTypeEnum == MessageTypeEnum.VOICE)) {
            IAiRobotService aiRobotService = aiRobotServiceProvider.getIfAvailable();
            if (aiRobotService != null) {
                aiRobotService.triggerReply(sessionId, senderUserId, messageType, chatMessage.getFileType(),
                        messageContent, chatMessage.getFileName(), chatMessage.getFileId());
            }
        }
    }

    // 处理webrtc信令：返回是否为有效的挂断信令
    private boolean handleRtcSignal(ChatMessage chatMessage, String senderUserId, String contactId,
                                    String sessionId, String messageContent) {
        JSONObject rtcSignal;
        try {
            rtcSignal = JSONUtil.parseObj(messageContent);
        } catch (Exception e) {
            throw new AppException("信令格式无效");
        }
        Object signalType = rtcSignal.get("type");
        JSONObject signalData = rtcSignal.getJSONObject("data");
        if (RTCSignalEnum.CALL_END.getType().equals(signalType)) {
            return handleCallEnd(chatMessage, senderUserId, contactId, sessionId, signalData);
        }
        // 被叫接听并发送 answer 后延长双方锁，避免慢速 ICE 期间响铃锁过期
        if (RTCSignalEnum.ANSWER.getType().equals(signalType)) {
            if (hasRtcLockPair(senderUserId, contactId, sessionId)) {
                redisUtils.extendRtcLock(senderUserId);
                redisUtils.extendRtcLock(contactId);
            }
        }
        if (RTCSignalEnum.ESTABLISHED.getType().equals(signalType)) {
            // 仅当双方通话锁都指向对方且属于本会话时才记录开始时间，防止伪造信令
            if (signalData != null && hasRtcLockPair(senderUserId, contactId, sessionId)) {
                redisUtils.setRtcStartTime(sessionId, signalData.get("messageId"));
                // 接通后把响铃短锁延长为正常通话时长
                redisUtils.extendRtcLock(senderUserId);
                redisUtils.extendRtcLock(contactId);
            }
        }
        return false;
    }

    // 挂断：必须确认发送方持有与当前联系人的通话锁才释放双方锁，避免任意好友伪造挂断清掉别人的锁
    private boolean handleCallEnd(ChatMessage chatMessage, String senderUserId, String contactId,
                                  String sessionId, JSONObject signalData) {
        JSONObject senderLock = parseRtcLock(redisUtils.getRtcLock(senderUserId));
        if (senderLock == null || !contactId.equals(senderLock.getStr("contactId"))
                || !sessionId.equals(senderLock.getStr("sessionId"))) {
            return false;
        }
        redisUtils.rtcUnlock(senderUserId);
        redisUtils.rtcUnlock(contactId);
        String rtcDataStr = redisUtils.removeRtcStartTime(sessionId);
        Long messageId = signalData == null ? null : signalData.getLong("messageId");
        JSONObject callData = new JSONObject();
        if (!StringTools.isEmpty(rtcDataStr)) {
            // 接通后挂断：正常挂断或异常挂断
            JSONObject rtcData = JSONUtil.parseObj(rtcDataStr);
            if (messageId == null) {
                messageId = rtcData.getLong("messageId");
            }
            long startTime = rtcData.getLong("startTime");
            callData.set("startTime", startTime);
            callData.set("duration", System.currentTimeMillis() - startTime);
            boolean abnormal = signalData != null && Boolean.TRUE.equals(signalData.getBool("abnormal"));
            callData.set("status", abnormal ? CallStatusEnum.ABNORMAL.getStatus() : CallStatusEnum.NORMAL.getStatus());
        } else {
            // 未接通挂断（拒绝接听/取消呼叫）
            callData.set("status", CallStatusEnum.REJECT.getStatus());
        }
        if (messageId != null) {
            // 只允许更新本会话内的消息，防止越权篡改他人消息
            chatMessageMapper.updateMessageDataInSession(messageId, sessionId, callData.toString());
            // 更新推送消息的data，让聊天页实时刷新通话状态
            chatMessage.setData(callData.toString());
        }
        return true;
    }

    // 校验成对通话锁并返回锁里的会话会话 id，锁不存在或不是单聊直接拒绝
    private String requireRtcSessionId(String senderUserId, String contactId, UserContactTypeEnum contactTypeEnum) {
        if (contactTypeEnum != UserContactTypeEnum.USER) {
            throw new AppException("通话不存在");
        }
        JSONObject senderLock = parseRtcLock(redisUtils.getRtcLock(senderUserId));
        String sessionId = senderLock == null ? null : senderLock.getStr("sessionId");
        if (StringTools.isEmpty(sessionId) || !hasRtcLockPair(senderUserId, contactId, sessionId)) {
            throw new AppException("通话不存在");
        }
        return sessionId;
    }

    // 双方通话锁都存在、属于同一会话且互相指向对方
    private boolean hasRtcLockPair(String senderUserId, String contactId, String sessionId) {
        JSONObject senderLock = parseRtcLock(redisUtils.getRtcLock(senderUserId));
        JSONObject contactLock = parseRtcLock(redisUtils.getRtcLock(contactId));
        return senderLock != null && contactLock != null
                && sessionId.equals(senderLock.getStr("sessionId"))
                && sessionId.equals(contactLock.getStr("sessionId"))
                && contactId.equals(senderLock.getStr("contactId"))
                && senderUserId.equals(contactLock.getStr("contactId"));
    }

    private JSONObject parseRtcLock(String data) {
        if (StringTools.isEmpty(data)) {
            return null;
        }
        try {
            return JSONUtil.parseObj(data);
        } catch (Exception e) {
            return null;
        }
    }
}
