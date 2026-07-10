package code.dream.zchat.service.impl;

import code.dream.zchat.entity.enums.MessageStatusEnum;
import code.dream.zchat.entity.enums.MessageTypeEnum;
import code.dream.zchat.entity.enums.UserContactStatusEnum;
import code.dream.zchat.entity.enums.UserContactTypeEnum;
import code.dream.zchat.entity.po.ChatMessage;
import code.dream.zchat.entity.po.ChatSessionUser;
import code.dream.zchat.entity.po.User;
import code.dream.zchat.entity.po.UserContact;
import code.dream.zchat.entity.req.chat.GetMsgListReq;
import code.dream.zchat.entity.res.chat.ChatMessageRes;
import code.dream.zchat.entity.res.common.PageRes;
import code.dream.zchat.exception.AppException;
import code.dream.zchat.mapper.ChatMessageMapper;
import code.dream.zchat.mapper.ChatSessionUserMapper;
import code.dream.zchat.mapper.UserContactMapper;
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
    private final ChannelContextUtils channelContextUtils;

    @Override
    public PageRes<ChatMessageRes> getMsgList(GetMsgListReq getMsgListReq) {
        // 当前用户id
        String currUserId = UserContextUtils.getUser().getUserId();
        // 联系人id
        String contactId = getMsgListReq.getContactId();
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
        // 会话id
        String sessionId = chatSessionUser.getSessionId();
        IPage<ChatMessageRes> page = new Page<>(getMsgListReq.getPage(), getMsgListReq.getPageSize());
        return PageRes.fromPage(chatMessageMapper.selectChatMessages(page, sessionId, getMsgListReq.getMaxMessageId()));
    }

    @Override
    public void recall(Long messageId) {
        // 检查消息是否存在和消息类型
        ChatMessageRes message = chatMessageMapper.selectChatMessageById(messageId);
        if (message == null) {
            throw new AppException("消息不存在");
        }
        if (!ArrayUtils.contains(new int[]{
                MessageTypeEnum.TEXT.getType(),
                MessageTypeEnum.FILE.getType(),
                MessageTypeEnum.PERSONAL_CARD.getType()
        }, message.getMessageType())) {
            throw new AppException("该类型消息不能撤回");
        }
        // 检查消息状态
        if (!MessageStatusEnum.SENT.getStatus().equals(message.getStatus())) {
            throw new AppException("消息未发送");
        }
        // 检查是不是当前用户发送的
        User user = UserContextUtils.getUser();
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
    }
}
