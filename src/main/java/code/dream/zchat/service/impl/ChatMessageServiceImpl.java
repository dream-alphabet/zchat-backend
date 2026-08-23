package code.dream.zchat.service.impl;

import cn.hutool.core.bean.BeanUtil;
import code.dream.zchat.collector.ChatMessageMetricsCollector;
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
import code.dream.zchat.utils.UserContextUtils;
import code.dream.zchat.websocket.utils.ChannelContextUtils;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.ArrayUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;

import static code.dream.zchat.constants.Constants.RECALL_MESSAGE_LIMIT;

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

    @Override
    public PageRes<ChatMessageRes> getMsgList(GetMsgListReq getMsgListReq) {
        // 当前用户id
        String currUserId = UserContextUtils.getUser().getUserId();
        // 会话id
        String sessionId = getSessionId(currUserId, getMsgListReq.getContactId());
        IPage<ChatMessageRes> page = new Page<>(getMsgListReq.getPage(), getMsgListReq.getPageSize());
        return PageRes.fromPage(chatMessageMapper.selectChatMessages(page, sessionId, getMsgListReq.getMaxMessageId(), currUserId));
    }

    @Override
    public PageRes<ChatMessageRes> searchMsgList(SearchMsgReq searchMsgReq) {
        // 当前用户id
        String currUserId = UserContextUtils.getUser().getUserId();
        // 会话id
        String sessionId = getSessionId(currUserId, searchMsgReq.getContactId());
        IPage<ChatMessageRes> page = new Page<>(searchMsgReq.getPage(), searchMsgReq.getPageSize());
        // 只搜索已发送的消息（排除已撤回）
        return PageRes.fromPage(chatMessageMapper.searchMsgList(page, sessionId, searchMsgReq.getKeyword(), MessageStatusEnum.SENT.getStatus(), currUserId));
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
        if (chatSessionUserMapper.selectOne(queryWrapper) == null) {
            throw new AppException("消息不存在");
        }
        // 比目标消息更新的消息数量，目标消息所在页（倒序分页）= (count + pageSize) / pageSize
        int count = chatMessageMapper.countMsgAbove(message.getSessionId(), messageId);
        return (count + pageSize) / pageSize;
    }

    // 校验联系人和会话，返回会话id
    private String getSessionId(String currUserId, String contactId) {
        // 参数校验
        UserContactTypeEnum typeEnum = UserContactTypeEnum.getByPrefix(contactId);
        if (typeEnum == null) {
            throw new AppException("联系人id无效");
        }
        UserContact userContact = userContactMapper.findByUserIdAndContactId(currUserId, contactId);
        if (userContact == null || !UserContactStatusEnum.FRIEND.getStatus().equals(userContact.getStatus())) {
            throw new AppException("您与对方还不是好友");
        }
        LambdaQueryWrapper<ChatSessionUser> queryWrapper = new LambdaQueryWrapper<>();
        queryWrapper.eq(ChatSessionUser::getUserId, currUserId);
        queryWrapper.eq(ChatSessionUser::getContactId, contactId);
        ChatSessionUser chatSessionUser = chatSessionUserMapper.selectOne(queryWrapper);
        if (chatSessionUser == null) {
            throw new AppException("会话不存在");
        }
        return chatSessionUser.getSessionId();
    }

    @Override
    @Transactional
    public void recall(Long messageId) {
        // 检查是不是当前用户发送的
        User user = UserContextUtils.getUser();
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
        // 检查距离发送时间是否小于5分钟
        long now = System.currentTimeMillis();
        if (now - message.getSendTime() >= RECALL_MESSAGE_LIMIT) {
            throw new AppException("发送超过5分钟的消息不能撤回");
        }
        // 修改消息状态
        LambdaUpdateWrapper<ChatMessage> updateWrapper = new LambdaUpdateWrapper<>();
        updateWrapper.set(ChatMessage::getStatus, MessageStatusEnum.RECALLED.getStatus());
        updateWrapper.eq(ChatMessage::getMessageId, messageId);
        update(updateWrapper);
        // 向接收方发送撤回消息通知
        channelContextUtils.recallMessage(message);
        // 更新会话的lastMessage
        LambdaUpdateWrapper<ChatSession> updateSessionWrapper = new LambdaUpdateWrapper<>();
        updateSessionWrapper.eq(ChatSession::getSessionId, message.getSessionId());
        updateSessionWrapper.set(ChatSession::getLastMessage, message.getSendUserNickname() + "撤回了一条消息");
        updateSessionWrapper.set(ChatSession::getLastReceiveTime, now);
        chatSessionMapper.update(updateSessionWrapper);
    }

    @Override
    public ChatMessageRes share(ShareMsgReq shareMsgReq) {
        ChatMessage message = getById(shareMsgReq.getMessageId());
        // 参数校验
        if (message == null) {
            throw new AppException("消息不存在");
        }
        if (!MessageStatusEnum.SENT.getStatus().equals(message.getStatus())) {
            throw new AppException("消息未发送");
        }
        Integer contactType = shareMsgReq.getContactType();
        UserContactTypeEnum contactTypeEnum = UserContactTypeEnum.getByType(contactType);
        if (contactTypeEnum == null) {
            throw new AppException("联系人类型无效");
        }
        String contactId = shareMsgReq.getContactId();
        // 查询会话
        User currUser = UserContextUtils.getUser();
        String currUserId = currUser.getUserId();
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
        message.setMessageId(null);
        message.setSessionId(sessionId);
        message.setSendUserId(currUserId);
        message.setSendTime(now);
        message.setContactId(contactId);
        message.setContactType(contactTypeEnum.getType());
        // 插入消息
        save(message);
        // 更新lastMessage和lastReceiveTime
        String lastMessage = message.getMessageContent();
        // 系统通知群聊不需要表示谁说的
        if (!Objects.equals(message.getMessageType(), MessageTypeEnum.SYSTEM_NOTICE.getType())) {
            lastMessage = (contactTypeEnum == UserContactTypeEnum.GROUP ? currUser.getNickname() + ": " : "") + lastMessage;
        }
        // 如果是用户发送的消息，收集对应指标
        chatMessageMetricsCollector.recordChatMessage(message);
        LambdaUpdateWrapper<ChatSession> updateWrapper = new LambdaUpdateWrapper<>();
        updateWrapper.eq(ChatSession::getSessionId, sessionId);
        updateWrapper.set(ChatSession::getLastMessage, lastMessage);
        updateWrapper.set(ChatSession::getLastReceiveTime, now);
        chatSessionMapper.update(updateWrapper);
        // 封装响应数据
        ChatMessageRes res = BeanUtil.copyProperties(message, ChatMessageRes.class);
        res.setSendUserNickname(currUser.getNickname());
        // 如果是群聊, 设置一下contactName
        if (contactTypeEnum == UserContactTypeEnum.GROUP) {
            Group group = groupMapper.selectById(contactId);
            res.setContactName(group.getGroupName());
        }
        channelContextUtils.sendChatMessage(res);
        return res;
    }
}
