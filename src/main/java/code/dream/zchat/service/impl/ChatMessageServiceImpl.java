package code.dream.zchat.service.impl;

import cn.hutool.core.bean.BeanUtil;
import code.dream.zchat.collector.ChatMessageMetricsCollector;
import code.dream.zchat.controller.FileController;
import code.dream.zchat.entity.enums.GroupStatusEnum;
import code.dream.zchat.entity.enums.MessageStatusEnum;
import code.dream.zchat.entity.enums.MessageTypeEnum;
import code.dream.zchat.entity.enums.UserContactStatusEnum;
import code.dream.zchat.entity.enums.UserContactTypeEnum;
import code.dream.zchat.entity.po.*;
import code.dream.zchat.entity.req.chat.GetMsgListReq;
import code.dream.zchat.entity.req.chat.SearchMsgReq;
import code.dream.zchat.entity.req.chat.ShareMsgReq;
import code.dream.zchat.entity.res.chat.ChatMessageRes;
import code.dream.zchat.entity.res.common.PageRes;
import code.dream.zchat.exception.AppException;
import code.dream.zchat.mapper.*;
import code.dream.zchat.service.IChatMessageService;
import code.dream.zchat.service.ai.IAiRobotService;
import code.dream.zchat.utils.StringTools;
import code.dream.zchat.utils.TransactionUtils;
import code.dream.zchat.utils.UserContextUtils;
import code.dream.zchat.websocket.utils.ChannelContextUtils;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.ArrayUtils;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;

import static code.dream.zchat.constants.Constants.RECALL_MESSAGE_LIMIT;
import static code.dream.zchat.constants.Constants.ROBOT_USER_ID;

/**
 * <p>
 * 聊天消息表 服务实现类
 * </p>
 *
 * @author dream
 * @since 2026-03-02
 */
@Service
@RequiredArgsConstructor
public class ChatMessageServiceImpl extends ServiceImpl<ChatMessageMapper, ChatMessage> implements IChatMessageService {
    private final ChatMessageMapper chatMessageMapper;
    private final UserContactMapper userContactMapper;
    private final ChatSessionUserMapper chatSessionUserMapper;
    private final ChatSessionMapper chatSessionMapper;
    private final ChannelContextUtils channelContextUtils;
    private final ChatMessageMetricsCollector chatMessageMetricsCollector;
    private final GroupMapper groupMapper;
    private final ObjectProvider<IAiRobotService> aiRobotServiceProvider;

    @Override
    public PageRes<ChatMessageRes> getMsgList(GetMsgListReq getMsgListReq) {
        // 当前用户id
        String currUserId = UserContextUtils.getUser().getUserId();
        SessionAccess access = getSessionAccess(currUserId, getMsgListReq.getContactId());
        IPage<ChatMessageRes> page = new Page<>(getMsgListReq.getPage(), getMsgListReq.getPageSize());
        return PageRes.fromPage(chatMessageMapper.selectChatMessages(page, access.sessionId(),
                getMsgListReq.getMaxMessageId(), currUserId, access.minSendTime()));
    }

    @Override
    public PageRes<ChatMessageRes> searchMsgList(SearchMsgReq searchMsgReq) {
        // 当前用户id
        String currUserId = UserContextUtils.getUser().getUserId();
        SessionAccess access = getSessionAccess(currUserId, searchMsgReq.getContactId());
        IPage<ChatMessageRes> page = new Page<>(searchMsgReq.getPage(), searchMsgReq.getPageSize());
        // 只搜索已发送的消息（排除已撤回）
        return PageRes.fromPage(chatMessageMapper.searchMsgList(page, access.sessionId(),
                searchMsgReq.getKeyword(), MessageStatusEnum.SENT.getStatus(), currUserId, access.minSendTime()));
    }

    @Override
    public Integer getMsgPageNum(Long messageId, Integer pageSize) {
        // 当前用户id
        String currUserId = UserContextUtils.getUser().getUserId();
        ChatMessage message = chatMessageMapper.selectById(messageId);
        if (message == null) {
            throw new AppException("消息不存在");
        }
        // 校验消息是否在当前用户的会话中
        LambdaQueryWrapper<ChatSessionUser> queryWrapper = new LambdaQueryWrapper<>();
        queryWrapper.eq(ChatSessionUser::getUserId, currUserId);
        queryWrapper.eq(ChatSessionUser::getSessionId, message.getSessionId());
        ChatSessionUser sessionUser = chatSessionUserMapper.selectOne(queryWrapper);
        if (sessionUser == null) {
            throw new AppException("消息不存在");
        }
        Long minSendTime = null;
        Long clearTime = sessionUser.getClearTime();
        if (clearTime != null && clearTime > 0 && message.getSendTime() != null
                && message.getSendTime() < clearTime) {
            throw new AppException("消息不存在");
        }
        if (UserContactTypeEnum.GROUP.getType().equals(message.getContactType())) {
            UserContact groupContact = userContactMapper.findByUserIdAndContactId(currUserId, message.getContactId());
            if (groupContact == null || groupContact.getCreateTime() == null
                    || message.getSendTime() == null || message.getSendTime() < groupContact.getCreateTime()) {
                throw new AppException("消息不存在");
            }
            minSendTime = groupContact.getCreateTime();
        } else if (clearTime != null && clearTime > 0) {
            minSendTime = clearTime;
        }
        // 比目标消息更新的消息数量，目标消息所在页（倒序分页）= (count + pageSize) / pageSize
        int count = chatMessageMapper.countMsgAboveSince(message.getSessionId(), messageId, minSendTime);
        return (count + pageSize) / pageSize;
    }

    // 校验联系人和会话，返回会话id及群聊入群时间过滤条件
    private SessionAccess getSessionAccess(String currUserId, String contactId) {
        // 参数校验
        UserContactTypeEnum typeEnum = UserContactTypeEnum.getByPrefix(contactId);
        if (typeEnum == null) {
            throw new AppException("联系人id无效");
        }
        UserContact userContact = userContactMapper.findByUserIdAndContactId(currUserId, contactId);
        boolean friend = userContact != null
                && (UserContactStatusEnum.FRIEND.getStatus().equals(userContact.getStatus())
                || (typeEnum == UserContactTypeEnum.USER
                && (UserContactStatusEnum.BLOCK.getStatus().equals(userContact.getStatus())
                || UserContactStatusEnum.BE_BLOCKED.getStatus().equals(userContact.getStatus()))));
        // 被对方删除或拉黑后仍保留自己的历史会话可读（只读，不能发送）
        boolean historyOnly = typeEnum == UserContactTypeEnum.USER && userContact != null
                && UserContactStatusEnum.BE_DELETED.getStatus().equals(userContact.getStatus());
        if (!friend && !historyOnly) {
            throw new AppException("您与对方还不是好友");
        }
        LambdaQueryWrapper<ChatSessionUser> queryWrapper = new LambdaQueryWrapper<>();
        queryWrapper.eq(ChatSessionUser::getUserId, currUserId);
        queryWrapper.eq(ChatSessionUser::getContactId, contactId);
        ChatSessionUser chatSessionUser = chatSessionUserMapper.selectOne(queryWrapper);
        if (chatSessionUser == null) {
            throw new AppException("会话不存在");
        }
        // 群聊只展示入群之后的消息；单聊按当前用户清空时间过滤旧历史
        Long minSendTime = typeEnum == UserContactTypeEnum.GROUP
                ? userContact.getCreateTime() : chatSessionUser.getClearTime();
        if (minSendTime != null && minSendTime <= 0) {
            minSendTime = null;
        }
        return new SessionAccess(chatSessionUser.getSessionId(), minSendTime);
    }

    private record SessionAccess(String sessionId, Long minSendTime) {
    }

    @Override
    @Transactional
    public void recall(Long messageId) {
        // 检查是不是当前用户发送的
        User user = UserContextUtils.getUser();
        // 先锁源消息行，与并发转发/重复撤回串行
        ChatMessage locked = chatMessageMapper.selectByIdForUpdate(messageId);
        if (locked == null) {
            throw new AppException("消息不存在");
        }
        // 检查消息是否存在和消息类型
        ChatMessageRes message = chatMessageMapper.selectChatMessageById(messageId, user.getUserId());
        if (message == null) {
            throw new AppException("消息不存在");
        }
        if (!ArrayUtils.contains(new int[]{
                MessageTypeEnum.TEXT.getType(),
                MessageTypeEnum.FILE.getType(),
                MessageTypeEnum.PERSONAL_CARD.getType(),
                MessageTypeEnum.VOICE.getType(),
                MessageTypeEnum.CHAT_RECORD.getType()
        }, message.getMessageType())) {
            throw new AppException("该类型消息不能撤回");
        }
        // 检查消息状态
        if (!MessageStatusEnum.SENT.getStatus().equals(message.getStatus())) {
            throw new AppException("消息未发送");
        }
        if (!user.getUserId().equals(message.getSendUserId())) {
            throw new AppException("不是您发送的消息");
        }
        // 已退群/清空会话的用户不能再用旧消息id撤回，否则会改动仍有效群聊的历史和最新摘要
        SessionAccess access = getSessionAccess(user.getUserId(), message.getContactId());
        if (!access.sessionId().equals(message.getSessionId())
                || (access.minSendTime() != null
                && (message.getSendTime() == null || message.getSendTime() < access.minSendTime()))) {
            throw new AppException("消息不存在");
        }
        // 检查距离发送时间是否小于5分钟
        long now = System.currentTimeMillis();
        if (now - message.getSendTime() >= RECALL_MESSAGE_LIMIT) {
            throw new AppException("发送超过5分钟的消息不能撤回");
        }
        // 修改消息状态并清除原文/文件元数据，避免历史接口仍能读到撤回内容
        LambdaUpdateWrapper<ChatMessage> updateWrapper = new LambdaUpdateWrapper<>();
        updateWrapper.set(ChatMessage::getStatus, MessageStatusEnum.RECALLED.getStatus());
        updateWrapper.set(ChatMessage::getMessageContent, "");
        updateWrapper.set(ChatMessage::getData, null);
        updateWrapper.set(ChatMessage::getFileId, null);
        updateWrapper.set(ChatMessage::getFileName, null);
        updateWrapper.set(ChatMessage::getFileType, null);
        updateWrapper.set(ChatMessage::getFileSize, null);
        updateWrapper.eq(ChatMessage::getMessageId, messageId);
        update(updateWrapper);
        // 事务提交后再清理文件鉴权缓存，避免回滚时白丢缓存、或提交前窗口内重建出旧判权
        java.util.List<Integer> evictedFileIds = new java.util.ArrayList<>();
        if (message.getFileId() != null) {
            evictedFileIds.add(message.getFileId());
        }
        if (MessageTypeEnum.CHAT_RECORD.getType().equals(message.getMessageType())) {
            evictedFileIds.addAll(chatMessageMapper.selectRecordFileIds(messageId));
            // 撤回快照消息后删除文件关系，后续孤儿清理才能回收对应文件
            chatMessageMapper.deleteRecordFileByMessageId(messageId);
        }
        // 收藏随原消息撤回失效，同时删除收藏的文件关系（收藏记录保留，列表展示“消息已失效”）
        chatMessageMapper.deleteFavoriteFilesByMessageId(messageId);
        if (!evictedFileIds.isEmpty()) {
            TransactionUtils.afterCommit(() -> evictedFileIds.forEach(FileController::evictFile));
        }
        // 推送给接收方的撤回通知不能携带撤回前的原文/文件元数据
        message.setMessageContent("");
        message.setData(null);
        message.setFileId(null);
        message.setFileName(null);
        message.setFileType(null);
        message.setFileSize(null);
        message.setStatus(MessageStatusEnum.RECALLED.getStatus());
        // 事务提交后再向接收方发送撤回消息通知
        TransactionUtils.afterCommit(() -> channelContextUtils.recallMessage(message));
        // 只有撤回的是会话最新一条消息时才更新lastMessage，避免覆盖更新的消息摘要
        if (chatMessageMapper.countMsgAbove(message.getSessionId(), messageId) == 0) {
            LambdaUpdateWrapper<ChatSession> updateSessionWrapper = new LambdaUpdateWrapper<>();
            updateSessionWrapper.eq(ChatSession::getSessionId, message.getSessionId());
            // 与并发发送抢同一行时，只有本消息仍不早于当前最新消息才允许覆盖会话摘要
            updateSessionWrapper.and(w -> w.isNull(ChatSession::getLastReceiveTime)
                    .or().le(ChatSession::getLastReceiveTime, message.getSendTime()));
            updateSessionWrapper.set(ChatSession::getLastMessage, message.getSendUserNickname() + "撤回了一条消息");
            // 不把时间推到 now：已清空会话的用户按 clear_time <= last_receive_time 过滤，撤回旧消息不应让会话重新出现
            updateSessionWrapper.set(ChatSession::getLastReceiveTime, message.getSendTime());
            chatSessionMapper.update(updateSessionWrapper);
        }
    }

    @Override
    @Transactional
    public ChatMessageRes share(ShareMsgReq shareMsgReq) {
        // 与撤回串行，避免把撤回前的旧内容复制到新会话
        ChatMessage message = chatMessageMapper.selectByIdForUpdate(shareMsgReq.getMessageId());
        // 参数校验
        if (message == null) {
            throw new AppException("消息不存在");
        }
        if (!MessageStatusEnum.SENT.getStatus().equals(message.getStatus())) {
            throw new AppException("消息未发送");
        }
        // 只允许转发普通内容消息（系统通知、通话/信令消息不能转发，避免接收方误触发通话页）
        if (!ArrayUtils.contains(new int[]{
                MessageTypeEnum.TEXT.getType(),
                MessageTypeEnum.FILE.getType(),
                MessageTypeEnum.PERSONAL_CARD.getType(),
                MessageTypeEnum.VOICE.getType(),
                MessageTypeEnum.CHAT_RECORD.getType()
        }, message.getMessageType())) {
            throw new AppException("该类型消息不能转发");
        }
        Integer contactType = shareMsgReq.getContactType();
        UserContactTypeEnum contactTypeEnum = UserContactTypeEnum.getByType(contactType);
        if (contactTypeEnum == null) {
            throw new AppException("联系人类型无效");
        }
        String contactId = shareMsgReq.getContactId();
        // 校验接收方类型与id前缀一致
        if (UserContactTypeEnum.getByPrefix(contactId) != contactTypeEnum) {
            throw new AppException("联系人类型无效");
        }
        // 查询会话
        User currUser = UserContextUtils.getUser();
        String currUserId = currUser.getUserId();
        // 校验与接收方仍是好友且类型一致、群聊未解散，防止写错 contact_type 或往已解散群转发
        UserContact targetContact = userContactMapper.findByUserIdAndContactId(currUserId, contactId);
        if (targetContact == null || !contactTypeEnum.getType().equals(targetContact.getContactType())) {
            throw new AppException("您与对方不是好友关系");
        }
        if (contactTypeEnum == UserContactTypeEnum.USER) {
            // 和单聊发送一致：拉黑方仍可转发，被拉黑方转发失败
            UserContact reverseContact = userContactMapper.findByUserIdAndContactId(contactId, currUserId);
            boolean matchedFriend = UserContactStatusEnum.FRIEND.getStatus().equals(targetContact.getStatus())
                    && reverseContact != null
                    && UserContactStatusEnum.FRIEND.getStatus().equals(reverseContact.getStatus());
            boolean matchedBlocked = UserContactStatusEnum.BLOCK.getStatus().equals(targetContact.getStatus())
                    && reverseContact != null
                    && UserContactStatusEnum.BE_BLOCKED.getStatus().equals(reverseContact.getStatus());
            if (!matchedFriend && !matchedBlocked) {
                if (UserContactStatusEnum.BE_BLOCKED.getStatus().equals(targetContact.getStatus())) {
                    throw new AppException("消息已发出，但被对方拒收了");
                }
                throw new AppException("您与对方不是好友关系");
            }
        } else if (!UserContactStatusEnum.FRIEND.getStatus().equals(targetContact.getStatus())) {
            throw new AppException("您与对方不是好友关系");
        }
        Group targetGroup = null;
        if (contactTypeEnum == UserContactTypeEnum.GROUP) {
            targetGroup = org.springframework.transaction.support.TransactionSynchronizationManager
                    .isActualTransactionActive()
                    ? groupMapper.selectByIdForUpdate(contactId)
                    : groupMapper.selectById(contactId);
            if (targetGroup == null) {
                throw new AppException("群聊不存在");
            }
            if (!GroupStatusEnum.NORMAL.getStatus().equals(targetGroup.getStatus())) {
                throw new AppException("群聊状态异常");
            }
        }
        // 校验原消息属于当前用户所在的会话，防止越权读取他人消息
        LambdaQueryWrapper<ChatSessionUser> sourceQuery = new LambdaQueryWrapper<>();
        sourceQuery.eq(ChatSessionUser::getUserId, currUserId);
        sourceQuery.eq(ChatSessionUser::getSessionId, message.getSessionId());
        ChatSessionUser sourceSessionUser = chatSessionUserMapper.selectOne(sourceQuery);
        if (sourceSessionUser == null) {
            throw new AppException("消息不存在");
        }
        // 当前用户已清空/删除该会话时，清空时间之前的消息不能再通过转发接口读取
        Long sourceClearTime = sourceSessionUser.getClearTime();
        if (sourceClearTime != null && sourceClearTime > 0
                && (message.getSendTime() == null || message.getSendTime() < sourceClearTime)) {
            throw new AppException("消息不存在");
        }
        // 群聊来源消息同样要按入群时间过滤，防止通过转发接口读取入群前历史
        if (UserContactTypeEnum.GROUP.getType().equals(message.getContactType())) {
            UserContact sourceGroup = userContactMapper.findByUserIdAndContactId(currUserId, message.getContactId());
            if (sourceGroup == null
                    || !UserContactTypeEnum.GROUP.getType().equals(sourceGroup.getContactType())
                    || !UserContactStatusEnum.FRIEND.getStatus().equals(sourceGroup.getStatus())
                    || sourceGroup.getCreateTime() == null
                    || message.getSendTime() == null
                    || message.getSendTime() < sourceGroup.getCreateTime()) {
                throw new AppException("消息不存在");
            }
        }
        LambdaQueryWrapper<ChatSessionUser> queryWrapper = new LambdaQueryWrapper<>();
        queryWrapper.eq(ChatSessionUser::getUserId, currUserId);
        queryWrapper.eq(ChatSessionUser::getContactId, contactId);
        ChatSessionUser chatSessionUser = chatSessionUserMapper.selectOne(queryWrapper);
        if (chatSessionUser == null) {
            throw new AppException("会话不存在");
        }
        // 因为是转发消息，只需要修改发送方和接收方相关信息
        String sessionId = chatSessionUser.getSessionId();
        long now = System.currentTimeMillis();
        Long sourceMessageId = message.getMessageId();
        message.setMessageId(null);
        // 转发是独立消息，不能复用原消息的客户端幂等ID，否则会撞 (send_user_id, client_msg_id) 唯一索引
        message.setClientMsgId(null);
        message.setSessionId(sessionId);
        message.setSendUserId(currUserId);
        message.setSendTime(now);
        message.setContactId(contactId);
        message.setContactType(contactTypeEnum.getType());
        // 转发只带消息本体：剥离原会话的引用快照与 @ 对象，避免跨群误标有人@我或引用错会话
        message.setData(stripChatDataExtras(message.getData()));
        // 插入消息
        save(message);
        // 转发聊天记录快照时复制快照文件关系，接收方才能访问快照里的文件
        if (MessageTypeEnum.CHAT_RECORD.getType().equals(message.getMessageType())) {
            for (Integer fileId : chatMessageMapper.selectRecordFileIds(sourceMessageId)) {
                chatMessageMapper.insertRecordFile(message.getMessageId(), fileId);
            }
        }
        // 群聊里发送方显示名优先用自己在目标群的群昵称（与普通发送一致）
        String senderName = currUser.getNickname();
        if (contactTypeEnum == UserContactTypeEnum.GROUP
                && !StringTools.isEmpty(targetContact.getGroupNickname())) {
            senderName = targetContact.getGroupNickname();
        }
        // 更新lastMessage和lastReceiveTime
        String lastMessage = message.getMessageContent();
        // 系统通知群聊不需要表示谁说的
        if (!Objects.equals(message.getMessageType(), MessageTypeEnum.SYSTEM_NOTICE.getType())) {
            lastMessage = (contactTypeEnum == UserContactTypeEnum.GROUP ? senderName + ": " : "") + lastMessage;
        }
        if (lastMessage != null && lastMessage.codePointCount(0, lastMessage.length()) > 2000) {
            lastMessage = StringTools.substringByCodePoints(lastMessage, 2000);
        }
        // 如果是用户发送的消息，收集对应指标
        chatMessageMetricsCollector.recordChatMessage(message);
        LambdaUpdateWrapper<ChatSession> updateWrapper = new LambdaUpdateWrapper<>();
        updateWrapper.eq(ChatSession::getSessionId, sessionId);
        updateWrapper.and(w -> w.isNull(ChatSession::getLastReceiveTime)
                .or().le(ChatSession::getLastReceiveTime, now));
        updateWrapper.set(ChatSession::getLastMessage, lastMessage);
        updateWrapper.set(ChatSession::getLastReceiveTime, now);
        chatSessionMapper.update(updateWrapper);
        // 封装响应数据
        ChatMessageRes res = BeanUtil.copyProperties(message, ChatMessageRes.class);
        res.setSendUserNickname(senderName);
        // 如果是群聊, 设置一下contactName
        if (contactTypeEnum == UserContactTypeEnum.GROUP && targetGroup != null) {
            res.setContactName(targetGroup.getGroupName());
        }
        // 事务提交后再推送，避免回滚后客户端已收到消息
        TransactionUtils.afterCommit(() -> {
            channelContextUtils.sendChatMessage(res);
            dispatchRobotReply(currUserId, sessionId, message);
        });
        return res;
    }

    // 转发给机器人同样需要触发 AI 回复，与直接发送保持同一路由规则
    private void dispatchRobotReply(String senderUserId, String sessionId, ChatMessage message) {
        if (!ROBOT_USER_ID.equals(message.getContactId())
                || !UserContactTypeEnum.USER.getType().equals(message.getContactType())) {
            return;
        }
        MessageTypeEnum messageTypeEnum = MessageTypeEnum.getByType(message.getMessageType());
        if (messageTypeEnum != MessageTypeEnum.TEXT && messageTypeEnum != MessageTypeEnum.FILE
                && messageTypeEnum != MessageTypeEnum.VOICE
                && messageTypeEnum != MessageTypeEnum.PERSONAL_CARD
                && messageTypeEnum != MessageTypeEnum.CHAT_RECORD) {
            return;
        }
        IAiRobotService aiRobotService = aiRobotServiceProvider.getIfAvailable();
        if (aiRobotService != null) {
            aiRobotService.triggerReply(sessionId, senderUserId, message.getMessageType(), message.getFileType(),
                    message.getMessageContent(), message.getFileName(), message.getFileId());
        }
    }

    private String stripChatDataExtras(String data) {
        if (StringTools.isEmpty(data)) {
            return data;
        }
        JSONObject obj;
        try {
            obj = JSONUtil.parseObj(data);
        } catch (Exception e) {
            return data;
        }
        boolean hasExtras = obj.containsKey("reply") || obj.containsKey("atUserIds")
                || obj.containsKey("atNames") || obj.containsKey("atAll");
        if (!hasExtras) {
            return data;
        }
        obj.remove("reply");
        obj.remove("atUserIds");
        obj.remove("atNames");
        obj.remove("atAll");
        return obj.isEmpty() ? null : obj.toString();
    }
}
