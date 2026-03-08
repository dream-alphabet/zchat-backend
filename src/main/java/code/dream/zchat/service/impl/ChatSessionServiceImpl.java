package code.dream.zchat.service.impl;

import code.dream.zchat.entity.enums.MessageStatusEnum;
import code.dream.zchat.entity.enums.MessageTypeEnum;
import code.dream.zchat.entity.enums.UserContactStatusEnum;
import code.dream.zchat.entity.enums.UserContactTypeEnum;
import code.dream.zchat.entity.po.*;
import code.dream.zchat.entity.req.chat.SendMsgReq;
import code.dream.zchat.entity.res.chat.ChatMessageRes;
import code.dream.zchat.entity.res.chat.ChatSessionRes;
import code.dream.zchat.exception.AppException;
import code.dream.zchat.mapper.ChatMessageMapper;
import code.dream.zchat.mapper.ChatSessionMapper;
import code.dream.zchat.mapper.ChatSessionUserMapper;
import code.dream.zchat.mapper.UserContactMapper;
import code.dream.zchat.service.IChatSessionService;
import code.dream.zchat.utils.UserContextUtils;
import code.dream.zchat.websocket.utils.ChannelContextUtils;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;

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
    private final ChannelContextUtils channelContextUtils;

    @Override
    public List<ChatSessionRes> getSessionList() {
        // 当前用户
        User currUser = UserContextUtils.getUser();
        return chatSessionUserMapper.getSessionList(currUser.getUserId());
    }

    @Override
    public ChatMessageRes sendMessage(SendMsgReq sendMsgReq) {
        // 参数校验
        Integer contactType = sendMsgReq.getContactType();
        UserContactTypeEnum typeEnum = UserContactTypeEnum.getByType(contactType);
        if (typeEnum == null) {
            throw new AppException("联系人类型无效");
        }
        Integer messageType = sendMsgReq.getMessageType();
        MessageTypeEnum messageTypeEnum = MessageTypeEnum.getByType(messageType);
        if (messageTypeEnum == null) {
            throw new AppException("消息类型无效");
        }
        String contactId = sendMsgReq.getContactId();
        User user = UserContextUtils.getUser();
        // 判断当前用户和联系人是否是好友关系
        String currUserId = user.getUserId();
        UserContact userContact = userContactMapper.findByUserIdAndContactId(currUserId, contactId);
        if (userContact == null || !UserContactStatusEnum.FRIEND.getStatus().equals(userContact.getStatus())) {
            throw new AppException("您与对方不是好友关系");
        }
        // 查询会话
        LambdaQueryWrapper<ChatSessionUser> queryWrapper = new LambdaQueryWrapper<>();
        queryWrapper.eq(ChatSessionUser::getUserId, currUserId);
        queryWrapper.eq(ChatSessionUser::getContactId, contactId);
        ChatSessionUser chatSessionUser = chatSessionUserMapper.selectOne(queryWrapper);
        if (chatSessionUser == null) {
            throw new AppException("会话不存在");
        }
        String sessionId = chatSessionUser.getSessionId();
        // TODO 判断是否是文件消息
        // 插入消息
        long now = System.currentTimeMillis();
        ChatMessage chatMessage = new ChatMessage();
        chatMessage.setSessionId(sessionId);
        chatMessage.setMessageType(messageType);
        chatMessage.setMessageContent(sendMsgReq.getMessageContent());
        chatMessage.setContactId(contactId);
        chatMessage.setContactType(contactType);
        chatMessage.setSendUserId(currUserId);
        chatMessage.setSendTime(now);
        chatMessage.setStatus(MessageStatusEnum.SENT.getStatus());
        chatMessageMapper.insert(chatMessage);
        ChatMessageRes res = chatMessageMapper.getChatMessageById(chatMessage.getMessageId());
        channelContextUtils.sendMessage(res);
        return res;
    }
}
