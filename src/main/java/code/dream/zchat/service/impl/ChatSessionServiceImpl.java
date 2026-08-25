package code.dream.zchat.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import code.dream.zchat.collector.ChatMessageMetricsCollector;
import code.dream.zchat.config.AppConfigProperties;
import code.dream.zchat.entity.enums.*;
import code.dream.zchat.entity.po.*;
import code.dream.zchat.entity.req.chat.SendMsgReq;
import code.dream.zchat.entity.res.chat.ChatMessageRes;
import code.dream.zchat.entity.res.chat.ChatSessionRes;
import code.dream.zchat.exception.AppException;
import code.dream.zchat.mapper.*;
import code.dream.zchat.service.IChatSessionService;
import code.dream.zchat.service.ai.IAiRobotService;
import code.dream.zchat.utils.FileTools;
import code.dream.zchat.utils.RedisUtils;
import code.dream.zchat.utils.StringTools;
import code.dream.zchat.utils.UserContextUtils;
import code.dream.zchat.websocket.utils.ChannelContextUtils;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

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
    private final ChatFileMapper chatFileMapper;
    private final ChannelContextUtils channelContextUtils;
    private final UserMapper userMapper;
    private final AppConfigProperties appConfigProperties;
    private final GroupMapper groupMapper;
    private final ChatSessionMapper chatSessionMapper;
    private final ChatMessageMetricsCollector chatMessageMetricsCollector;
    private final RedisUtils redisUtils;
    private final ObjectProvider<IAiRobotService> aiRobotServiceProvider;

    @Override
    public List<ChatSessionRes> getSessionList() {
        // 当前用户
        User currUser = UserContextUtils.getUser();
        return chatSessionUserMapper.getSessionList(currUser.getUserId());
    }

    @Override
    @Transactional
    public ChatMessageRes sendMessage(SendMsgReq sendMsgReq, String senderUserId) {
        // 参数校验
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
        String contactId = sendMsgReq.getContactId();
        // 判断当前用户和联系人是否是好友关系
        UserContact userContact = userContactMapper.findByUserIdAndContactId(senderUserId, contactId);
        if (userContact == null || !UserContactStatusEnum.FRIEND.getStatus().equals(userContact.getStatus())) {
            throw new AppException("您与对方不是好友关系");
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
            if (!GroupStatusEnum.NORMAL.getStatus().equals(group.getStatus())) {
                throw new AppException("群聊状态异常");
            }
        }
        String sessionId = chatSessionUser.getSessionId();
        String messageContent = sendMsgReq.getMessageContent();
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
        }
        UserContact contact = userContactMapper.findByUserIdAndContactId(contactId, senderUserId);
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
        // 聊天记录消息校验快照(1~100条)
        if (MessageTypeEnum.CHAT_RECORD == messageTypeEnum) {
            try {
                if (StringTools.isEmpty(data)) {
                    throw new AppException("聊天记录无效");
                }
                if (data.length() > 1024 * 1024) {
                    throw new AppException("聊天记录无效");
                }
                int count = JSONUtil.parseObj(data).getJSONArray("messages").size();
                if (count < 1 || count > 100) {
                    throw new AppException("聊天记录无效");
                }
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
            // 文件
            MultipartFile file = sendMsgReq.getFile();
            if (file == null) {
                throw new AppException("文件为空");
            }
            // 文件大小
            long fileSize = file.getSize();
            // 文件名
            String filename = file.getOriginalFilename();
            if (filename == null) {
                throw new AppException("文件名为空");
            }
            // 文件类型
            FileTypeEnum fileType = FileTypeEnum.getByExt(filename);
            // 校验文件大小
            FileTools.validateFileSize(fileType, fileSize);
            // 计算文件哈希
            String fileHash = FileTools.getFileHash(file);
            ChatFile chatFile = chatFileMapper.getByHashAndSize(fileHash, fileSize);
            // 数据库中没有找到文件
            if (chatFile == null) {
                chatFile = new ChatFile();
                chatFile.setFileHash(fileHash);
                chatFile.setFileSize(fileSize);
                chatFile.setFileType(fileType.getType());
                chatFileMapper.insert(chatFile);
                // 将用户上传的文件保存到指定目录
                String savePath = FileTools.saveFile(file, chatFile.getId(), appConfigProperties.getFileFolder() + "/" + MESSAGE_FOLDER);
                // 如果上传的是视频，生成封面图
                if (fileType == FileTypeEnum.VIDEO) {
                    FileTools.generateCover(savePath, chatFile.getId(), appConfigProperties.getFileFolder() + "/" + MESSAGE_FOLDER);
                }
            }
            chatMessage.setFileId(chatFile.getId());
            chatMessage.setFileName(filename);
            chatMessage.setFileType(fileType.getType());
            chatMessage.setFileSize(fileSize);
        }
        chatMessage.setStatus(MessageStatusEnum.SENT.getStatus());
        User sender = userMapper.selectById(senderUserId);
        // 机器人用户没有数据库记录，用固定昵称构造发送方
        if (sender == null && ROBOT_USER_ID.equals(senderUserId)) {
            sender = new User();
            sender.setUserId(ROBOT_USER_ID);
            sender.setNickname(ROBOT_NICKNAME);
        }
        // 是否为挂断信令（用于挂断后将通话状态推送给挂断方自己）
        boolean isCallEndSignal = false;
        // 发送方昵称(为空说明是机器人)
        String senderNickname = sender == null ? ROBOT_NICKNAME : sender.getNickname();
        // 如果是webrtc信令消息，不需要插入到数据库
        if (messageTypeEnum != MessageTypeEnum.RTC_SIGNAL) {
            chatMessageMapper.insert(chatMessage);
            // 更新lastMessage和lastReceiveTime
            String lastMessage = messageContent;
            // 系统通知群聊不需要表示谁说的
            if (messageTypeEnum != MessageTypeEnum.SYSTEM_NOTICE) {
                if (!StringTools.isEmpty(userContact.getGroupNickname())) {
                    senderNickname = userContact.getGroupNickname();
                }
                lastMessage = (contactTypeEnum == UserContactTypeEnum.GROUP ? senderNickname + ": " : "") + lastMessage;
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
            // 发送的是webrtc信令消息
            JSONObject rtcSignal = JSONUtil.parseObj(messageContent);
            Object signalType = rtcSignal.get("type");
            JSONObject signalData = rtcSignal.getJSONObject("data");
            isCallEndSignal = RTCSignalEnum.CALL_END.getType().equals(signalType);
            // 如果是挂断，释放双方的锁, 记录通话状态和持续时间
            if (RTCSignalEnum.CALL_END.getType().equals(signalType)) {
                redisUtils.rtcUnlock(senderUserId);
                redisUtils.rtcUnlock(contactId);
                String rtcDataStr = redisUtils.removeRtcStartTime(sessionId);
                // 通话消息id（前端信令中携带，未接通时兜底为null）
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
                    chatMessageMapper.updateMessageData(messageId, callData.toString());
                    // 更新推送消息的data，让聊天页实时刷新通话状态
                    chatMessage.setData(callData.toString());
                }
            } else if (RTCSignalEnum.ESTABLISHED.getType().equals(signalType)) {
                // 连接建立成功，记录开始时间
                redisUtils.setRtcStartTime(sessionId, signalData.get("messageId"));
            }
        }
        ChatMessageRes res = BeanUtil.copyProperties(chatMessage, ChatMessageRes.class);
        res.setSendUserNickname(senderNickname);
        // 如果是群聊，需要把sendUserNickname设置为groupNickname
        if (contactTypeEnum == UserContactTypeEnum.GROUP
                && !StringTools.isEmpty(userContact.getGroupNickname())) {
            res.setSendUserNickname(userContact.getGroupNickname());
        }
        // 如果是私聊，需要把sendUserNickname设置为备注(接收方设置发送方的备注)
        if (contactTypeEnum == UserContactTypeEnum.USER) {
            if (!StringTools.isEmpty(contact.getRemark())) {
                res.setSendUserNickname(contact.getRemark());
            }
        }
        // 挂断信令额外推送给挂断方自己，用于实时更新挂断方聊天页的通话状态
        if (isCallEndSignal && !StringTools.isEmpty(res.getData())) {
            channelContextUtils.sendChatMessageToUser(res, senderUserId);
        }
        channelContextUtils.sendChatMessage(res);
        // 发给机器人的消息触发ai回复(文本/图片/文件/语音), 异步处理
        // 注意: triggerReply的contactId传的是发送方用户id(回复的接收方), 不是机器人id
        if (contactTypeEnum == UserContactTypeEnum.USER && ROBOT_USER_ID.equals(contactId)
                && (messageTypeEnum == MessageTypeEnum.TEXT || messageTypeEnum == MessageTypeEnum.FILE
                        || messageTypeEnum == MessageTypeEnum.VOICE)) {
            IAiRobotService aiRobotService = aiRobotServiceProvider.getIfAvailable();
            if (aiRobotService != null) {
                aiRobotService.triggerReply(sessionId, senderUserId, messageType, chatMessage.getFileType(),
                        messageContent, chatMessage.getFileName(), chatMessage.getFileId());
            }
        }
        return res;
    }
}
