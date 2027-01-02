package code.dream.zchat.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import cn.hutool.json.JSONNull;
import code.dream.zchat.collector.ChatMessageMetricsCollector;
import code.dream.zchat.entity.enums.*;
import code.dream.zchat.entity.po.*;
import code.dream.zchat.entity.req.chat.SendMsgReq;
import code.dream.zchat.entity.req.chat.UnreadSyncReq;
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
import code.dream.zchat.websocket.entity.UnreadCountDO;
import code.dream.zchat.websocket.entity.UnreadCursorDO;
import code.dream.zchat.websocket.entity.UnreadTypeEnum;
import code.dream.zchat.websocket.utils.ChannelContextUtils;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.util.Collections;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static code.dream.zchat.constants.Constants.MESSAGE_FOLDER;
import static code.dream.zchat.constants.Constants.ROBOT_NICKNAME;
import static code.dream.zchat.constants.Constants.ROBOT_USER_ID;
import static code.dream.zchat.constants.Constants.UPLOAD_QUOTA_BYTES_PER_MINUTE;
import static code.dream.zchat.constants.Constants.UPLOAD_QUOTA_KEY_PREFIX;
import static code.dream.zchat.constants.Constants.UPLOAD_QUOTA_WINDOW_SECONDS;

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
    private final UserContactApplyMapper userContactApplyMapper;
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
    public List<UnreadCountDO> syncUnread(UnreadSyncReq req) {
        String userId = UserContextUtils.getUser().getUserId();
        List<UnreadCursorDO> cursors = new ArrayList<>();
        Map<String, Long> raw = req == null ? null : req.getCursors();
        if (raw != null) {
            for (Map.Entry<String, Long> entry : raw.entrySet()) {
                String sid = entry.getKey();
                Long lastId = entry.getValue();
                if (sid == null || sid.isEmpty() || sid.length() > 64 || lastId == null || lastId < 0) {
                    continue;
                }
                cursors.add(new UnreadCursorDO(sid, lastId));
                if (cursors.size() >= 1000) {
                    break;
                }
            }
        }
        User user = userMapper.selectById(userId);
        long lastOffTime = user == null || user.getLastOffTime() == null ? 0L : user.getLastOffTime();
        List<UnreadCountDO> result = new ArrayList<>(
                chatMessageMapper.getUnreadCountWithCursors(userId, lastOffTime, cursors));
        Long lastApplyId = req == null ? null : req.getLastApplyId();
        if (lastApplyId != null && lastApplyId < 0) {
            lastApplyId = null;
        }
        UnreadCountDO apply = userContactApplyMapper.getUnreadCountWithCursor(userId, lastOffTime, lastApplyId);
        if (apply != null && apply.getUnreadCount() != null && apply.getUnreadCount() > 0) {
            apply.setSessionId(UnreadTypeEnum.CONTACT_APPLY.getType());
            result.add(apply);
        }
        return result;
    }

    @Override
    public ChatMessageRes sendMessage(SendMsgReq sendMsgReq, String senderUserId) {
        String clientMsgId = normalizeClientMsgId(sendMsgReq.getClientMsgId());
        // 非文件/语音消息不允许携带文件，避免大文件被解析后丢弃且绕过上传配额
        if (sendMsgReq.getFile() != null && !isUploadMessageType(sendMsgReq.getMessageType())) {
            throw new AppException("消息类型无效");
        }
        if (clientMsgId != null) {
            ChatMessage existing = chatMessageMapper.selectByClientMsgId(senderUserId, clientMsgId);
            if (existing != null) {
                return duplicateSendRes(existing, sendMsgReq, senderUserId);
            }
        }
        ChatFileService.PreparedFile preparedFile = null;
        String quotaKey = null;
        String quotaReservation = null;
        long quotaBytes = 0;
        boolean quotaReserved = false;
        boolean sent = false;
        try {
            // 文件消息先完成好友/会话/群状态等轻量校验，避免非法请求也先落盘大文件
            if (isUploadMessageType(sendMsgReq.getMessageType())) {
                validateMessageTarget(sendMsgReq, senderUserId, true);
                quotaBytes = sendMsgReq.getFile() == null ? 0L : sendMsgReq.getFile().getSize();
                if (quotaBytes > 0) {
                    quotaKey = UPLOAD_QUOTA_KEY_PREFIX + senderUserId;
                    quotaReservation = quotaKey + ":refund:" + java.util.UUID.randomUUID();
                    if (!redisUtils.tryAddQuota(quotaKey, quotaReservation, quotaBytes,
                            UPLOAD_QUOTA_BYTES_PER_MINUTE, UPLOAD_QUOTA_WINDOW_SECONDS)) {
                        throw new AppException("上传内容过多，请稍后再试");
                    }
                    quotaReserved = true;
                }
            }
            // 大文件在数据库事务外落临时文件并算哈希，避免慢文件 IO 占用数据库连接
            ChatFileService.PreparedFile prepared = prepareFileMessage(sendMsgReq);
            preparedFile = prepared;
            try {
                ChatMessageRes result = transactionTemplate.execute(
                        status -> doSendMessage(sendMsgReq, senderUserId, prepared));
                sent = true;
                return result;
            } catch (org.springframework.dao.DuplicateKeyException e) {
                // 并发重试时唯一索引兜底：首请求已提交则回滚本次事务并返回那条消息
                if (clientMsgId == null) {
                    throw e;
                }
                ChatMessage existing = chatMessageMapper.selectByClientMsgId(senderUserId, clientMsgId);
                if (existing == null) {
                    throw e;
                }
                return duplicateSendRes(existing, sendMsgReq, senderUserId);
            }
        } finally {
            chatFileService.discard(preparedFile);
            if (quotaReserved && !sent) {
                redisUtils.refundQuota(quotaKey, quotaReservation, quotaBytes);
            }
        }
    }

    private static String normalizeClientMsgId(String clientMsgId) {
        return StringTools.isEmpty(clientMsgId) ? null : clientMsgId.trim();
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void endActiveCallOnBlock(String userId, String contactId) {
        if (StringTools.isEmpty(userId) || StringTools.isEmpty(contactId) || userId.equals(contactId)) {
            return;
        }
        String userLockRaw = redisUtils.getRtcLock(userId);
        String contactLockRaw = redisUtils.getRtcLock(contactId);
        JSONObject userLock = ChannelContextUtils.parseRtcLock(userLockRaw);
        JSONObject contactLock = ChannelContextUtils.parseRtcLock(contactLockRaw);
        String sessionId = userLock == null ? null : userLock.getStr("sessionId");
        Long callMessageId = userLock == null ? null : userLock.getLong("callMessageId");
        // 只结束双方成对的当前通话，不能误清其中一方与第三人的通话
        if (StringTools.isEmpty(sessionId) || contactLock == null
                || !sessionId.equals(contactLock.getStr("sessionId"))
                || !contactId.equals(userLock.getStr("contactId"))
                || !userId.equals(contactLock.getStr("contactId"))
                || callMessageId == null
                || !java.util.Objects.equals(callMessageId, contactLock.getLong("callMessageId"))) {
            return;
        }
        JSONObject signalData = new JSONObject();
        signalData.set("messageId", callMessageId);
        signalData.set("abnormal", true);
        signalData.set("reason", "blocked");
        JSONObject signal = new JSONObject();
        signal.set("type", RTCSignalEnum.CALL_END.getType());
        signal.set("data", signalData);
        ChatMessage rtcMessage = new ChatMessage();
        rtcMessage.setSessionId(sessionId);
        rtcMessage.setMessageType(MessageTypeEnum.RTC_SIGNAL.getType());
        rtcMessage.setMessageContent(signal.toString());
        // 复用客户端挂断流程：释放双方锁并写回通话终态
        boolean ended = handleCallEnd(rtcMessage, userId, contactId, sessionId, signalData,
                new RtcLockPair(userLockRaw, contactLockRaw, sessionId, callMessageId));
        if (!ended || StringTools.isEmpty(rtcMessage.getData())) {
            return;
        }
        String content = rtcMessage.getMessageContent();
        String data = rtcMessage.getData();
        long now = System.currentTimeMillis();
        // 双方各自收到“对端发来的”callEnd，通话页才会匹配并立即退出；data 用于聊天页更新通话气泡
        for (String[] pair : new String[][]{{userId, contactId}, {contactId, userId}}) {
            ChatMessageRes res = new ChatMessageRes();
            res.setSessionId(sessionId);
            res.setMessageType(MessageTypeEnum.RTC_SIGNAL.getType());
            res.setMessageContent(content);
            res.setData(data);
            res.setSendUserId(pair[1]);
            res.setContactId(pair[0]);
            res.setContactType(UserContactTypeEnum.USER.getType());
            res.setSendTime(now);
            res.setStatus(MessageStatusEnum.SENT.getStatus());
            TransactionUtils.afterCommit(() -> channelContextUtils.sendChatMessageToUser(res, pair[0]));
        }
    }

    // 同一发送者+clientMsgId 的重试只允许返回同一条消息，防止把标识复用到别的会话
    private ChatMessageRes duplicateSendRes(ChatMessage existing, SendMsgReq sendMsgReq, String senderUserId) {
        if (!java.util.Objects.equals(existing.getContactId(), sendMsgReq.getContactId())
                || !java.util.Objects.equals(existing.getContactType(), sendMsgReq.getContactType())) {
            throw new AppException("消息标识重复");
        }
        ChatMessageRes res = BeanUtil.copyProperties(existing, ChatMessageRes.class);
        User contextUser = UserContextUtils.getUser();
        String senderNickname = contextUser != null && senderUserId.equals(contextUser.getUserId())
                ? contextUser.getNickname() : null;
        if (senderNickname == null) {
            User sender = ROBOT_USER_ID.equals(senderUserId) ? null : userMapper.selectById(senderUserId);
            senderNickname = sender == null ? ROBOT_NICKNAME : sender.getNickname();
        }
        if (UserContactTypeEnum.GROUP.getType().equals(existing.getContactType())) {
            UserContact senderContact = userContactMapper.findByUserIdAndContactId(senderUserId, existing.getContactId());
            if (senderContact != null && !StringTools.isEmpty(senderContact.getGroupNickname())) {
                senderNickname = senderContact.getGroupNickname();
            }
        } else if (UserContactTypeEnum.USER.getType().equals(existing.getContactType())) {
            // 私聊发送方名称使用接收方设置的备注，和首次发送响应保持一致
            UserContact receiverContact = userContactMapper.findByUserIdAndContactId(existing.getContactId(), senderUserId);
            if (receiverContact != null && !StringTools.isEmpty(receiverContact.getRemark())) {
                senderNickname = receiverContact.getRemark();
            }
        }
        res.setSendUserNickname(senderNickname);
        return res;
    }

    private boolean isUploadMessageType(Integer messageType) {
        MessageTypeEnum messageTypeEnum = MessageTypeEnum.getByType(messageType);
        return messageTypeEnum == MessageTypeEnum.FILE || messageTypeEnum == MessageTypeEnum.VOICE;
    }

    // data 递归最大深度，防止超深嵌套 JSON 打爆栈；解析前括号粗查阈值取 2 倍留余量（见 exceedsJsonDepth 调用）
    private static final int DATA_MAX_DEPTH = 32;

    // 递归收集 data / 聊天记录快照（含嵌套的 item.data 字符串）里的全部 fileId
    private java.util.Set<Integer> collectDataFileIds(Object node, int depth, String errorMessage) {
        if (depth > DATA_MAX_DEPTH) {
            throw new AppException(errorMessage);
        }
        java.util.Set<Integer> fileIds = new java.util.HashSet<>();
        if (node instanceof JSONObject obj) {
            Object fileId = obj.get("fileId");
            // JSON 里的 null 反序列化为 JSONNull，应视为未提供 fileId（如聊天记录里的文本消息）
            if (fileId != null && !(fileId instanceof JSONNull)) {
                Integer id;
                try {
                    id = obj.getInt("fileId");
                } catch (Exception e) {
                    throw new AppException(errorMessage);
                }
                if (id == null) {
                    throw new AppException(errorMessage);
                }
                fileIds.add(id);
            }
            for (java.util.Map.Entry<String, Object> entry : obj.entrySet()) {
                Object value = entry.getValue();
                if ("data".equals(entry.getKey()) && value instanceof CharSequence cs) {
                    String nested = cs.toString().trim();
                    if (!nested.isEmpty()) {
                        if (exceedsJsonDepth(nested, DATA_MAX_DEPTH * 2)) {
                            throw new AppException(errorMessage);
                        }
                        try {
                            Object parsed = nested.startsWith("[")
                                    ? JSONUtil.parseArray(nested) : JSONUtil.parseObj(nested);
                            fileIds.addAll(collectDataFileIds(parsed, depth + 1, errorMessage));
                        } catch (AppException e) {
                            throw e;
                        } catch (Exception e) {
                            throw new AppException(errorMessage);
                        }
                    }
                } else {
                    fileIds.addAll(collectDataFileIds(value, depth + 1, errorMessage));
                }
            }
        } else if (node instanceof Iterable<?> list) {
            for (Object item : list) {
                fileIds.addAll(collectDataFileIds(item, depth + 1, errorMessage));
            }
        }
        return fileIds;
    }

    // 粗查 JSON 嵌套深度：跳过字符串字面量后数括号，超限直接拒绝（避免 Hutool 递归解析栈溢出）
    private boolean exceedsJsonDepth(String json, int maxDepth) {
        int depth = 0;
        boolean inString = false;
        boolean escaped = false;
        for (int i = 0; i < json.length(); i++) {
            char c = json.charAt(i);
            if (inString) {
                if (escaped) {
                    escaped = false;
                } else if (c == '\\') {
                    escaped = true;
                } else if (c == '"') {
                    inString = false;
                }
                continue;
            }
            if (c == '"') {
                inString = true;
            } else if (c == '{' || c == '[') {
                if (++depth > maxDepth) {
                    return true;
                }
            } else if (c == '}' || c == ']') {
                depth--;
            }
        }
        return false;
    }

    // 校验 data 里出现的所有 fileId 都属于发送者可访问的会话（直接文件或快照文件），防止借 data 读到别人的文件
    private void validateDataFileIds(String data, String senderUserId) {
        java.util.Set<Integer> fileIds;
        try {
            fileIds = collectDataFileIds(JSONUtil.parseObj(data), 0, "消息附加数据无效");
        } catch (AppException e) {
            throw e;
        } catch (Exception e) {
            throw new AppException("消息附加数据无效");
        }
        if (fileIds.isEmpty()) {
            return;
        }
        // 快照消息本身会走专门校验并打标记，调用方已排除 CHAT_RECORD
        java.util.Set<Integer> accessible = new java.util.HashSet<>(
                chatMessageMapper.selectAccessibleFileIds(fileIds, senderUserId));
        if (!accessible.containsAll(fileIds)) {
            throw new AppException("消息附加数据无效");
        }
    }

    private record MessageCheck(UserContactTypeEnum contactTypeEnum, MessageTypeEnum messageTypeEnum,
                                String messageContent, String contactId, UserContact userContact,
                                String sessionId, Long minSendTime) {
    }

    // 可被引用的消息类型（与撤回/转发白名单一致）
    private static final java.util.Set<Integer> QUOTABLE_MESSAGE_TYPES = java.util.Set.of(
            MessageTypeEnum.TEXT.getType(), MessageTypeEnum.FILE.getType(),
            MessageTypeEnum.PERSONAL_CARD.getType(), MessageTypeEnum.VOICE.getType(),
            MessageTypeEnum.CHAT_RECORD.getType());
    private static final int REPLY_PREVIEW_LENGTH = 100;
    private static final int MAX_AT_USERS = 20;
    private static final int MAX_AT_NAME_LENGTH = 50;

    // 引用快照与 @ 提及统一由服务端归一化：客户端只能提 messageId 与名字，快照内容以服务端为准
    private String normalizeDataExtras(String rawData, UserContactTypeEnum contactTypeEnum,
                                       MessageTypeEnum messageTypeEnum, MessageCheck check,
                                       String senderUserId) {
        if (StringTools.isEmpty(rawData)) {
            return rawData;
        }
        JSONObject obj = JSONUtil.parseObj(rawData);
        Object replyRaw = obj.get("reply");
        Object atIdsRaw = obj.get("atUserIds");
        Object atNamesRaw = obj.get("atNames");
        Object atAllRaw = obj.get("atAll");
        if (replyRaw instanceof JSONNull) {
            replyRaw = null;
        }
        if (atIdsRaw instanceof JSONNull) {
            atIdsRaw = null;
        }
        if (atNamesRaw instanceof JSONNull) {
            atNamesRaw = null;
        }
        if (atAllRaw instanceof JSONNull) {
            atAllRaw = null;
        }
        if (replyRaw == null && atIdsRaw == null && atNamesRaw == null && atAllRaw == null) {
            return rawData;
        }
        obj.remove("reply");
        obj.remove("atUserIds");
        obj.remove("atNames");
        obj.remove("atAll");
        if (replyRaw != null) {
            obj.set("reply", buildReplySnapshot(replyRaw, check, senderUserId));
        }
        if (contactTypeEnum == UserContactTypeEnum.GROUP && messageTypeEnum == MessageTypeEnum.TEXT) {
            applyMentions(obj, atIdsRaw, atNamesRaw, atAllRaw, check.contactId());
        }
        return obj.toString();
    }

    private JSONObject buildReplySnapshot(Object replyRaw, MessageCheck check, String senderUserId) {
        if (!(replyRaw instanceof JSONObject replyObj)) {
            throw new AppException("引用的消息不存在或已撤回");
        }
        Long replyId;
        try {
            replyId = replyObj.getLong("messageId");
        } catch (Exception e) {
            throw new AppException("引用的消息不存在或已撤回");
        }
        if (replyId == null || replyId <= 0) {
            throw new AppException("引用的消息不存在或已撤回");
        }
        ChatMessageRes target = chatMessageMapper.selectChatMessageById(replyId, senderUserId);
        if (target == null
                || !check.sessionId().equals(target.getSessionId())
                || !MessageStatusEnum.SENT.getStatus().equals(target.getStatus())
                || !QUOTABLE_MESSAGE_TYPES.contains(target.getMessageType())
                || (check.minSendTime() != null && (target.getSendTime() == null
                || target.getSendTime() < check.minSendTime()))) {
            throw new AppException("引用的消息不存在或已撤回");
        }
        JSONObject reply = new JSONObject();
        // shortcut: 引用快照是发送时副本，原消息后来被撤回不会追溯隐藏；需要更严格语义时按 reply.messageId 校验状态
        reply.set("messageId", replyId);
        reply.set("sendUserId", target.getSendUserId() == null ? "" : target.getSendUserId());
        reply.set("sendUserName", target.getSendUserNickname() == null ? "" : target.getSendUserNickname());
        reply.set("messageType", target.getMessageType());
        String content = "";
        if (MessageTypeEnum.TEXT.getType().equals(target.getMessageType()) && target.getMessageContent() != null) {
            String text = target.getMessageContent();
            content = text.codePointCount(0, text.length()) > REPLY_PREVIEW_LENGTH
                    ? StringTools.substringByCodePoints(text, REPLY_PREVIEW_LENGTH) : text;
        }
        reply.set("content", content);
        return reply;
    }

    private void applyMentions(JSONObject obj, Object atIdsRaw, Object atNamesRaw,
                               Object atAllRaw, String groupId) {
        java.util.List<String> ids = new ArrayList<>();
        if (atIdsRaw != null) {
            if (!(atIdsRaw instanceof cn.hutool.json.JSONArray arr)) {
                throw new AppException("提及用户无效");
            }
            java.util.LinkedHashSet<String> seen = new java.util.LinkedHashSet<>();
            for (Object item : arr) {
                if (!(item instanceof String s) || s.trim().isEmpty()) {
                    throw new AppException("提及用户无效");
                }
                seen.add(s.trim());
            }
            if (seen.size() > MAX_AT_USERS) {
                throw new AppException("提及用户无效");
            }
            for (String id : seen) {
                UserContact member = userContactMapper.findByUserIdAndContactId(id, groupId);
                if (member == null
                        || !UserContactTypeEnum.GROUP.getType().equals(member.getContactType())
                        || !UserContactStatusEnum.FRIEND.getStatus().equals(member.getStatus())) {
                    throw new AppException("被@的用户不在群聊中");
                }
                ids.add(id);
            }
        }
        if (!ids.isEmpty()) {
            obj.set("atUserIds", ids);
            if (atNamesRaw instanceof JSONObject names) {
                JSONObject normalized = new JSONObject();
                for (String id : ids) {
                    Object value = names.get(id);
                    if (value instanceof String s && !s.trim().isEmpty()
                            && s.trim().length() <= MAX_AT_NAME_LENGTH) {
                        normalized.set(id, s.trim());
                    }
                }
                if (!normalized.isEmpty()) {
                    obj.set("atNames", normalized);
                }
            }
        }
        if (Boolean.TRUE.equals(atAllRaw)) {
            obj.set("atAll", true);
        }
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
        // MySQL varchar(2000) 按字符计数，这里统一用 code point 判断，避免 emoji 被按 UTF-16 长度误算
        int contentChars = messageContent.codePointCount(0, messageContent.length());
        if (messageTypeEnum == MessageTypeEnum.RTC_SIGNAL) {
            if (contentChars > 64 * 1024) {
                throw new AppException("信令内容过长");
            }
        } else if (contentChars > 2000) {
            throw new AppException("消息内容不能超过2000字");
        }
        String contactId = sendMsgReq.getContactId();
        // 校验 contactType 与 contactId 前缀/联系人类型一致，防止类型错配导致 NPE 或写错数据
        if (UserContactTypeEnum.getByPrefix(contactId) != contactTypeEnum) {
            throw new AppException("联系人类型无效");
        }
        if (!lookupTarget) {
            return new MessageCheck(contactTypeEnum, messageTypeEnum, messageContent, contactId, null, null, null);
        }
        // 判断当前用户和联系人是否是好友关系
        UserContact userContact = userContactMapper.findByUserIdAndContactId(senderUserId, contactId);
        if (userContact == null) {
            throw new AppException("您与对方不是好友关系");
        }
        if (!contactTypeEnum.getType().equals(userContact.getContactType())) {
            throw new AppException("联系人类型无效");
        }
        Integer contactStatus = userContact.getStatus();
        boolean isCallMessage = messageTypeEnum == MessageTypeEnum.VIDEO_CALL
                || messageTypeEnum == MessageTypeEnum.VOICE_CALL;
        if (contactTypeEnum == UserContactTypeEnum.USER) {
            // 拉黑不删除好友：拉黑方仍可发消息，被拉黑方发送失败并给出明确提示
            if (UserContactStatusEnum.BE_BLOCKED.getStatus().equals(contactStatus)) {
                throw new AppException(isCallMessage ? "对方已将你拉黑" : "消息已发出，但被对方拒收了");
            }
            if (!UserContactStatusEnum.FRIEND.getStatus().equals(contactStatus)
                    && !UserContactStatusEnum.BLOCK.getStatus().equals(contactStatus)) {
                throw new AppException("您与对方不是好友关系");
            }
        } else if (!UserContactStatusEnum.FRIEND.getStatus().equals(contactStatus)) {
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
            Group group = TransactionSynchronizationManager.isActualTransactionActive()
                    ? groupMapper.selectByIdForUpdate(contactId)
                    : groupMapper.selectById(contactId);
            if (group == null) {
                throw new AppException("群聊不存在");
            }
            if (!GroupStatusEnum.NORMAL.getStatus().equals(group.getStatus())) {
                throw new AppException("群聊状态异常");
            }
        }
        Long minSendTime = contactTypeEnum == UserContactTypeEnum.GROUP
                ? userContact.getCreateTime() : chatSessionUser.getClearTime();
        if (minSendTime != null && minSendTime <= 0) {
            minSendTime = null;
        }
        return new MessageCheck(contactTypeEnum, messageTypeEnum, messageContent, contactId,
                userContact, chatSessionUser.getSessionId(), minSendTime);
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
        // RTC 信令不查好友/会话（validateMessageTarget 里跳过），这里补查双方关系：
        // 通话中删好友后，旧锁还在，不能让被删除的人继续给已有通话发信令
        if (isRtcSignal && contactTypeEnum == UserContactTypeEnum.USER) {
            UserContact signalContact = userContactMapper.findByUserIdAndContactId(senderUserId, contactId);
            if (signalContact == null
                    || !UserContactStatusEnum.FRIEND.getStatus().equals(signalContact.getStatus())) {
                throw new AppException("您与对方不是好友关系");
            }
            UserContact reverseSignalContact = userContactMapper.findByUserIdAndContactId(contactId, senderUserId);
            if (reverseSignalContact == null
                    || !UserContactStatusEnum.FRIEND.getStatus().equals(reverseSignalContact.getStatus())) {
                throw new AppException("您与对方不是好友关系");
            }
        }
        // RTC 信令只能由当前成对通话锁的双方在单聊会话中发送，会话 id 以通话锁为准（不依赖会话 id 生成规则）
        RtcLockPair rtcLocks = messageTypeEnum == MessageTypeEnum.RTC_SIGNAL
                ? requireRtcLocks(senderUserId, contactId, contactTypeEnum)
                : null;
        String sessionId = rtcLocks != null ? rtcLocks.sessionId() : check.sessionId();
        // 音视频通话先校验呼叫条件；加锁放到消息插入后，锁里记录本次通话消息 id 以区分新旧通话
        boolean isCallMessage = messageTypeEnum == MessageTypeEnum.VIDEO_CALL
                || messageTypeEnum == MessageTypeEnum.VOICE_CALL;
        // 单聊消息一次查出接收方视角的联系人行，同时用于备注和反向关系校验；群聊/信令不需要
        UserContact contact = null;
        if (!isRtcSignal && contactTypeEnum == UserContactTypeEnum.USER) {
            contact = userContactMapper.findByUserIdAndContactId(contactId, senderUserId);
            boolean matchedFriend = contact != null
                    && UserContactStatusEnum.FRIEND.getStatus().equals(userContact.getStatus())
                    && UserContactStatusEnum.FRIEND.getStatus().equals(contact.getStatus());
            boolean matchedBlocked = contact != null
                    && UserContactStatusEnum.BLOCK.getStatus().equals(userContact.getStatus())
                    && UserContactStatusEnum.BE_BLOCKED.getStatus().equals(contact.getStatus());
            if (!matchedFriend && !matchedBlocked) {
                throw new AppException("您与对方不是好友关系");
            }
            // 拉黑期间双方都不能发起音视频通话（被拉黑方已在前面拦截）
            if (isCallMessage && !matchedFriend) {
                throw new AppException("你已将对方拉黑");
            }
        }
        if (isCallMessage) {
            if (contactTypeEnum != UserContactTypeEnum.USER) {
                throw new AppException("目前仅支持好友间音视频通话");
            }
            if (redisUtils.getHeartbeat(contactId) == null) {
                throw new AppException("对方不在线");
            }
        }
        // 插入消息
        long now = System.currentTimeMillis();
        ChatMessage chatMessage = new ChatMessage();
        chatMessage.setSessionId(sessionId);
        chatMessage.setMessageType(messageType);
        chatMessage.setMessageContent(messageContent);
        chatMessage.setContactId(contactId);
        chatMessage.setContactType(contactType);
        chatMessage.setClientMsgId(normalizeClientMsgId(sendMsgReq.getClientMsgId()));
        // RTC 信令不落库，附加数据无意义且可能被滥用，直接忽略
        String data = isRtcSignal ? null : sendMsgReq.getData();
        if (!StringTools.isEmpty(data)) {
            // 所有消息类型统一限制附加数据大小，防止超大 JSON 打满内存/数据库
            if (data.length() > 1024 * 1024) {
                throw new AppException("消息附加数据过大");
            }
            if (!JSONUtil.isTypeJSONObject(data)) {
                throw new AppException("消息附加数据无效");
            }
            // 先按括号深度粗查一遍，防止超深 JSON 在 Hutool 递归解析时就栈溢出
            if (exceedsJsonDepth(data, DATA_MAX_DEPTH * 2)) {
                throw new AppException("消息附加数据无效");
            }
            // data 里可能被机器人/客户端当作文件引用（包括嵌套结构），统一校验附件确实属于发送者可访问的会话
            if (messageTypeEnum != MessageTypeEnum.CHAT_RECORD) {
                validateDataFileIds(data, senderUserId);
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
                    fileIds.addAll(collectDataFileIds(item, 0, "聊天记录无效"));
                }
                // 一次查询校验全部 fileId（含快照里的嵌套聊天记录），避免合并转发时逐个文件查库
                if (!fileIds.isEmpty()) {
                    java.util.Set<Integer> accessible = new java.util.HashSet<>(
                            chatMessageMapper.selectAccessibleFileIds(fileIds, senderUserId));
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
        chatMessage.setData(normalizeDataExtras(chatMessage.getData(), contactTypeEnum,
                messageTypeEnum, check, senderUserId));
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
            if (isCallMessage) {
                Long callMessageId = chatMessage.getMessageId();
                // 加锁成功后直接用返回值做回滚释放，不再重新 getRtcLock，避免期间锁过期后被别人的新锁覆盖导致误删
                String senderLock = redisUtils.tryRtcLockReturningValue(senderUserId, sessionId, contactId, callMessageId);
                if (senderLock == null) {
                    throw new AppException("对方忙");
                }
                String contactLock = redisUtils.tryRtcLockReturningValue(contactId, sessionId, senderUserId, callMessageId);
                if (contactLock == null) {
                    // 因为对方正在通话，无法建立连接，释放刚刚获取的呼叫方锁
                    redisUtils.rtcUnlockIfEquals(senderUserId, senderLock);
                    throw new AppException("对方忙");
                }
                // 后续数据库写入失败回滚时释放双方通话锁，避免把双方锁到 TTL 过期
                releaseRtcLocksOnRollback(senderUserId, contactId, senderLock, contactLock);
            }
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
            if (lastMessage != null && lastMessage.codePointCount(0, lastMessage.length()) > 2000) {
                lastMessage = StringTools.substringByCodePoints(lastMessage, 2000);
            }
            // 如果是用户发送的消息，收集对应指标
            if (chatMessage.getSendUserId() != null) {
                chatMessageMetricsCollector.recordChatMessage(chatMessage);
            }
            LambdaUpdateWrapper<ChatSession> updateWrapper = new LambdaUpdateWrapper<>();
            updateWrapper.eq(ChatSession::getSessionId, sessionId);
            updateWrapper.and(w -> w.isNull(ChatSession::getLastReceiveTime)
                    .or().le(ChatSession::getLastReceiveTime, now));
            updateWrapper.set(ChatSession::getLastMessage, lastMessage);
            updateWrapper.set(ChatSession::getLastReceiveTime, now);
            chatSessionMapper.update(updateWrapper);
        } else {
            isCallEndSignal = handleRtcSignal(chatMessage, senderUserId, contactId, sessionId, messageContent, rtcLocks);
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

    // 事务未提交成功(校验失败/回滚)时释放通话锁（只删本次加锁写入的锁值）
    private void releaseRtcLocksOnRollback(String senderUserId, String contactId,
                                           String senderLockData, String contactLockData) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    if (status != STATUS_COMMITTED) {
                        redisUtils.rtcUnlockIfEquals(senderUserId, senderLockData);
                        redisUtils.rtcUnlockIfEquals(contactId, contactLockData);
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
        if (file == null || file.isEmpty()) {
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
        if (fileType == FileTypeEnum.IMAGE) {
            FileTools.validateImageDimensions(file);
        }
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
                        || messageTypeEnum == MessageTypeEnum.VOICE
                        || messageTypeEnum == MessageTypeEnum.PERSONAL_CARD
                        || messageTypeEnum == MessageTypeEnum.CHAT_RECORD)) {
            IAiRobotService aiRobotService = aiRobotServiceProvider.getIfAvailable();
            if (aiRobotService != null) {
                aiRobotService.triggerReply(sessionId, senderUserId, messageType, chatMessage.getFileType(),
                        messageContent, chatMessage.getFileName(), chatMessage.getFileId());
            }
        }
    }

    // 一次读取并校验成对通话锁，后续信令处理复用该快照避免读到新通话的锁
    private RtcLockPair requireRtcLocks(String senderUserId, String contactId, UserContactTypeEnum contactTypeEnum) {
        if (contactTypeEnum != UserContactTypeEnum.USER) {
            throw new AppException("通话不存在");
        }
        String senderLockRaw = redisUtils.getRtcLock(senderUserId);
        String contactLockRaw = redisUtils.getRtcLock(contactId);
        JSONObject senderLock = ChannelContextUtils.parseRtcLock(senderLockRaw);
        JSONObject contactLock = ChannelContextUtils.parseRtcLock(contactLockRaw);
        String sessionId = senderLock == null ? null : senderLock.getStr("sessionId");
        if (StringTools.isEmpty(sessionId) || contactLock == null
                || !sessionId.equals(contactLock.getStr("sessionId"))
                || !contactId.equals(senderLock.getStr("contactId"))
                || !senderUserId.equals(contactLock.getStr("contactId"))
                || !java.util.Objects.equals(senderLock.getLong("callMessageId"),
                contactLock.getLong("callMessageId"))) {
            throw new AppException("通话不存在");
        }
        return new RtcLockPair(senderLockRaw, contactLockRaw, sessionId, senderLock.getLong("callMessageId"));
    }

    private record RtcLockPair(String senderLock, String contactLock, String sessionId, Long callMessageId) {
    }

    // 新锁记录了本次通话消息 id，信令里的 messageId 不匹配说明是上一通电话的迟到信令（旧锁无该字段时按旧逻辑放行）
    private boolean isStaleCallSignal(Long signalMessageId, RtcLockPair rtcLocks) {
        Long callMessageId = rtcLocks.callMessageId();
        return callMessageId != null && !callMessageId.equals(signalMessageId);
    }

    // 通话消息必须属于当前会话且类型为音视频通话，防止用其它消息 id 覆盖 data
    private boolean isCallMessageInPair(Long messageId, String sessionId, String senderUserId, String contactId) {
        if (messageId == null) {
            return false;
        }
        ChatMessage callMessage = chatMessageMapper.selectById(messageId);
        if (callMessage == null || !sessionId.equals(callMessage.getSessionId())) {
            return false;
        }
        boolean callType = MessageTypeEnum.VIDEO_CALL.getType().equals(callMessage.getMessageType())
                || MessageTypeEnum.VOICE_CALL.getType().equals(callMessage.getMessageType());
        if (!callType) {
            return false;
        }
        return (senderUserId.equals(callMessage.getSendUserId()) && contactId.equals(callMessage.getContactId()))
                || (contactId.equals(callMessage.getSendUserId()) && senderUserId.equals(callMessage.getContactId()));
    }

    // 处理webrtc信令：返回是否为有效的挂断信令
    private boolean handleRtcSignal(ChatMessage chatMessage, String senderUserId, String contactId,
                                    String sessionId, String messageContent, RtcLockPair rtcLocks) {
        JSONObject rtcSignal;
        try {
            rtcSignal = JSONUtil.parseObj(messageContent);
        } catch (Exception e) {
            throw new AppException("信令格式无效");
        }
        Object signalType = rtcSignal.get("type");
        // candidates 的 data 是候选数组；callEnd/established 必须是对象，其他非法类型统一报业务错误
        boolean objectDataRequired = RTCSignalEnum.CALL_END.getType().equals(signalType)
                || RTCSignalEnum.ESTABLISHED.getType().equals(signalType);
        Object dataValue = rtcSignal.get("data");
        if (dataValue instanceof cn.hutool.json.JSONNull) {
            dataValue = null;
        }
        JSONObject signalData = null;
        if (dataValue instanceof JSONObject obj) {
            signalData = obj;
        } else if (dataValue != null && objectDataRequired) {
            throw new AppException("信令格式无效");
        }
        if (RTCSignalEnum.CALL_END.getType().equals(signalType)) {
            return handleCallEnd(chatMessage, senderUserId, contactId, sessionId, signalData, rtcLocks);
        }
        // 被叫接听并发送 answer 后延长双方锁，避免慢速 ICE 期间响铃锁过期
        if (RTCSignalEnum.ANSWER.getType().equals(signalType) && rtcLocks != null) {
            redisUtils.rtcExtendIfEquals(senderUserId, rtcLocks.senderLock());
            redisUtils.rtcExtendIfEquals(contactId, rtcLocks.contactLock());
        }
        if (RTCSignalEnum.ESTABLISHED.getType().equals(signalType) && signalData != null && rtcLocks != null) {
            Long messageId = parseLongOrNull(signalData, "messageId");
            if (!isStaleCallSignal(messageId, rtcLocks)
                    && isCallMessageInPair(messageId, sessionId, senderUserId, contactId)) {
                redisUtils.setRtcStartTime(sessionId, messageId);
                // 接通后把响铃短锁延长为正常通话时长
                redisUtils.rtcExtendIfEquals(senderUserId, rtcLocks.senderLock());
                redisUtils.rtcExtendIfEquals(contactId, rtcLocks.contactLock());
            }
        }
        return false;
    }

    // 客户端传入的 messageId 可能是任意类型，转换失败按 null 处理，避免当作 500 抛出
    private static Long parseLongOrNull(JSONObject json, String key) {
        if (json == null || json.get(key) == null) {
            return null;
        }
        try {
            return json.getLong(key);
        } catch (Exception e) {
            return null;
        }
    }

    // 挂断：必须确认发送方持有与当前联系人的通话锁才释放双方锁，避免任意好友伪造挂断清掉别人的锁
    private boolean handleCallEnd(ChatMessage chatMessage, String senderUserId, String contactId,
                                  String sessionId, JSONObject signalData, RtcLockPair rtcLocks) {
        if (rtcLocks == null) {
            return false;
        }
        Long signalMessageId = parseLongOrNull(signalData, "messageId");
        // 上一通电话的迟到/重复挂断信令不能释放新通话的锁和开始时间
        if (isStaleCallSignal(signalMessageId, rtcLocks)) {
            throw new AppException("通话不存在");
        }
        String rtcDataStr = redisUtils.removeRtcStartTimeIfLockMatches(
                senderUserId, rtcLocks.senderLock(), sessionId, rtcLocks.callMessageId());
        redisUtils.rtcUnlockIfEquals(senderUserId, rtcLocks.senderLock());
        redisUtils.rtcUnlockIfEquals(contactId, rtcLocks.contactLock());
        Long messageId = null;
        JSONObject callData = new JSONObject();
        if (!StringTools.isEmpty(rtcDataStr)) {
            // 接通后挂断：正常挂断或异常挂断
            JSONObject rtcData = JSONUtil.parseObj(rtcDataStr);
            Long storedMessageId = rtcData.getLong("messageId");
            if (isCallMessageInPair(signalMessageId, sessionId, senderUserId, contactId)) {
                messageId = signalMessageId;
            } else if (isCallMessageInPair(storedMessageId, sessionId, senderUserId, contactId)) {
                messageId = storedMessageId;
            }
            long startTime = rtcData.getLong("startTime");
            callData.set("startTime", startTime);
            callData.set("duration", System.currentTimeMillis() - startTime);
            boolean abnormal = signalData != null && Boolean.TRUE.equals(signalData.getBool("abnormal"));
            callData.set("status", abnormal ? CallStatusEnum.ABNORMAL.getStatus() : CallStatusEnum.NORMAL.getStatus());
        } else {
            // 未接通挂断（拒绝接听/取消呼叫）
            if (isCallMessageInPair(signalMessageId, sessionId, senderUserId, contactId)) {
                messageId = signalMessageId;
            }
            callData.set("status", CallStatusEnum.REJECT.getStatus());
        }
        if (messageId != null) {
            // 锁定通话消息行串行化双方同时挂断：如果对方已先写入正常/异常终态，迟到的“未接通”不能覆盖
            ChatMessage locked = chatMessageMapper.selectByIdForUpdate(messageId);
            Integer newStatus = callData.getInt("status");
            if (CallStatusEnum.REJECT.getStatus().equals(newStatus) && isTerminalCallData(locked == null ? null : locked.getData())) {
                // 推送仍带上已提交的真实通话数据，避免把客户端显示改回拒绝
                chatMessage.setData(locked.getData());
            } else {
                // 只允许更新本会话内的通话消息，防止越权篡改他人消息
                chatMessageMapper.updateMessageDataInSession(messageId, sessionId, callData.toString());
                // 更新推送消息的data，让聊天页实时刷新通话状态
                chatMessage.setData(callData.toString());
            }
        }
        return true;
    }

    private boolean isTerminalCallData(String data) {
        if (StringTools.isEmpty(data)) {
            return false;
        }
        try {
            Integer status = JSONUtil.parseObj(data).getInt("status");
            return CallStatusEnum.NORMAL.getStatus().equals(status)
                    || CallStatusEnum.ABNORMAL.getStatus().equals(status);
        } catch (Exception e) {
            return false;
        }
    }

}
