package code.dream.zchat.websocket.utils;

import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import code.dream.zchat.entity.enums.CallStatusEnum;
import code.dream.zchat.entity.enums.UserContactTypeEnum;
import code.dream.zchat.entity.po.User;
import code.dream.zchat.entity.res.chat.ChatMessageRes;
import code.dream.zchat.entity.res.chat.ChatSessionRes;
import code.dream.zchat.entity.res.contact.ContactApplyRes;
import code.dream.zchat.entity.res.contact.UserContactRes;
import code.dream.zchat.mapper.*;
import code.dream.zchat.utils.RedisUtils;
import code.dream.zchat.utils.StringTools;
import code.dream.zchat.websocket.entity.*;
import io.netty.channel.Channel;
import io.netty.channel.group.ChannelGroup;
import io.netty.channel.group.DefaultChannelGroup;
import io.netty.handler.codec.http.websocketx.TextWebSocketFrame;
import io.netty.util.AttributeKey;
import io.netty.util.concurrent.GlobalEventExecutor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 连接上下文工具
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ChannelContextUtils {
    /**
     * 用户id属性键
     */
    private static final AttributeKey<String> USER_ID = AttributeKey.newInstance("userId");
    /**
     * 用户id与channel的映射关系
     */
    private static final ConcurrentHashMap<String, Channel> USER_CHANNELS = new ConcurrentHashMap<>();
    /**
     * 群id与channelGroup的映射关系
     */
    private static final ConcurrentHashMap<String, ChannelGroup> GROUP_CHANNELS = new ConcurrentHashMap<>();

    private final RedisUtils redisUtils;
    private final UserMapper userMapper;
    private final UserContactMapper userContactMapper;
    private final ChatSessionUserMapper chatSessionUserMapper;
    private final ChatMessageMapper chatMessageMapper;
    private final UserContactApplyMapper userContactApplyMapper;
    private final MomentsPostMapper momentsPostMapper;

    /**
     * 将用户连接加入上下文
     *
     * @param channel 连接
     * @param userId  用户id
     */
    public void addChannel(Channel channel, String userId) {
        // 设置连接的用户id
        channel.attr(USER_ID).set(userId);
        // 将用户id与channel的映射关系存入map中
        USER_CHANNELS.put(userId, channel);
        // 查询用户加入的群聊
        List<UserContactRes> userContactList = userContactMapper.getUserContactList(userId, UserContactTypeEnum.GROUP.getType());
        // 用户加入的群聊
        List<String> groupIds = new ArrayList<>();
        for (UserContactRes userContactRes : userContactList) {
            String groupId = userContactRes.getContactId();
            groupIds.add(groupId);
            // 将用户加入群聊(ChannelGroup)
            addToGroup(userId, groupId);
        }
        // 保存心跳
        redisUtils.saveHeartbeat(userId);
        // 更新用户最后一次登录时间
        User updateUser = new User();
        updateUser.setUserId(userId);
        updateUser.setLastLoginTime(System.currentTimeMillis());
        userMapper.updateById(updateUser);
        // 发送ws初始化数据(离线消息)
        User user = userMapper.selectById(userId);
        // 获取用户最后一次下线时间
        Long lastOffTime = user.getLastOffTime();
        // 查询未读消息数量
        List<UnreadCountDO> unreadCountList = chatMessageMapper.getUnreadCount(userId, groupIds, lastOffTime);
        // 获取未读联系人申请数量
        Integer applyUnreadCount = userContactApplyMapper.getUnreadCount(userId, lastOffTime);
        unreadCountList.add(new UnreadCountDO(UnreadTypeEnum.CONTACT_APPLY.getType(), applyUnreadCount));
        // 获取未读朋友圈动态数量（好友列表）
        List<String> friendIds = userContactMapper.getUserContactList(userId, UserContactTypeEnum.USER.getType())
                .stream()
                .map(UserContactRes::getContactId)
                .toList();
        int momentsUnreadCount = momentsPostMapper.getUnreadCount(friendIds, userId, lastOffTime);
        unreadCountList.add(new UnreadCountDO(UnreadTypeEnum.SHARE.getType(), momentsUnreadCount));
        // 封装消息，发送到客户端更新消息未读数量
        ServerMsg msg = new ServerMsg(ServerMsgTypeEnum.UNREAD_COUNT.getType(), unreadCountList);
        sendToClient(msg, UserContactTypeEnum.USER.getType(), userId);
        log.info("用户id: {}连接成功", userId);
    }

    /**
     * 将用户加入ChannelGroup
     *
     * @param userId  用户id
     * @param groupId 群聊id
     */
    public void addToGroup(String userId, String groupId) {
        // 获取ChannelGroup
        ChannelGroup channelGroup = GROUP_CHANNELS.get(groupId);
        if (channelGroup == null) {
            channelGroup = new DefaultChannelGroup(GlobalEventExecutor.INSTANCE);
            GROUP_CHANNELS.put(groupId, channelGroup);
        }
        Channel channel = USER_CHANNELS.get(userId);
        // 将用户的channel加入ChannelGroup
        if (channel != null) {
            channelGroup.add(channel);
        }
    }

    /**
     * 获取用户id
     *
     * @param channel 通道
     * @return 用户id
     */
    public String getUserId(Channel channel) {
        return channel.attr(USER_ID).get();
    }

    /**
     * 将用户连接从上下文移除
     *
     * @param channel 连接
     */
    public void removeChannel(Channel channel) {
        String userId = getUserId(channel);
        if (!StringUtils.hasText(userId)) {
            return;
        }
        // 将用户id与channel的映射关系从map中移除
        Channel removed = USER_CHANNELS.remove(userId);
        if (removed == null) {
            return;
        }
        log.info("删除心跳: {}", userId);
        // 删除心跳
        redisUtils.removeHeartbeat(userId);
        // 更新用户下线时间
        User update = new User();
        update.setUserId(userId);
        update.setLastOffTime(System.currentTimeMillis());
        userMapper.updateById(update);
        // 检查用户是否正在音视频通话
        String data = redisUtils.rtcUnlock(userId);
        if (!StringTools.isEmpty(data)) {
            JSONObject rtcData = JSONUtil.parseObj(data);
            String sessionId = rtcData.getStr("sessionId");
            String contactId = rtcData.getStr("contactId");
            redisUtils.rtcUnlock(contactId);
            String rtcStartTime = redisUtils.removeRtcStartTime(sessionId);
            // 统计结束时间和通话状态
            if (!StringTools.isEmpty(rtcStartTime)) {
                JSONObject rtcStartTimeData = JSONUtil.parseObj(rtcStartTime);
                long startTime = rtcStartTimeData.getLong("startTime");
                rtcStartTimeData.set("duration", System.currentTimeMillis() - startTime);
                // 连接异常断开，记为异常挂断
                rtcStartTimeData.set("status", CallStatusEnum.ABNORMAL.getStatus());
                chatMessageMapper.updateMessageData(rtcStartTimeData.getLong("messageId"), rtcStartTimeData.toString());
            }
        }
    }

    /**
     * 发送聊天消息
     *
     * @param chatMessage 消息数据
     */
    public void sendChatMessage(ChatMessageRes chatMessage) {
        Integer contactType = chatMessage.getContactType();
        String contactId = chatMessage.getContactId();
        sendToClient(new ServerMsg(ServerMsgTypeEnum.CHAT.getType(), chatMessage), contactType, contactId);
    }

    /**
     * 发送聊天消息给指定用户（用于将消息推送给发送方自己）
     *
     * @param chatMessage 消息数据
     * @param userId      用户id
     */
    public void sendChatMessageToUser(ChatMessageRes chatMessage, String userId) {
        sendToClient(new ServerMsg(ServerMsgTypeEnum.CHAT.getType(), chatMessage), UserContactTypeEnum.USER.getType(), userId);
    }

    /**
     * 推送机器人输入中状态
     * @param userId 用户id
     * @param sessionId 会话id
     */
    public void sendAiTyping(String userId, String sessionId) {
        JSONObject data = new JSONObject();
        data.set("sessionId", sessionId);
        sendToClient(new ServerMsg(ServerMsgTypeEnum.AI_TYPING.getType(), data), UserContactTypeEnum.USER.getType(), userId);
    }

    /**
     * 发送联系人申请
     *
     * @param contactApply 联系人申请数据
     */
    public void sendContactApply(ContactApplyRes contactApply) {
        String receiveUserId = contactApply.getReceiveUserId();
        sendToClient(new ServerMsg(ServerMsgTypeEnum.CONTACT_APPLY.getType(), contactApply), UserContactTypeEnum.USER.getType(), receiveUserId);
    }

    // 发送联系人改变消息
    public void sendAddContact(String applyUserId, String contactId, Integer contactType, String sessionId) {
        // 先向申请方发送联系人和会话信息
        UserContactRes applyRes = userContactMapper.getUserContact(applyUserId, contactId, contactType);
        ChatSessionRes applySessionRes = chatSessionUserMapper.getSession(sessionId, applyUserId);
        ServerMsg applyMsg = new ServerMsg(ServerMsgTypeEnum.ADD_CONTACT.getType(), new AddContactMsg(contactType, applyRes, applySessionRes));
        sendToClient(applyMsg, UserContactTypeEnum.USER.getType(), applyUserId);
        // 如果是私聊，那接收方也需要, 此时contactId就是接收方id
        if (UserContactTypeEnum.USER.getType().equals(contactType)) {
            UserContactRes receiveRes = userContactMapper.getUserContact(contactId, applyUserId, contactType);
            ChatSessionRes receiveSessionRes = chatSessionUserMapper.getSession(sessionId, contactId);
            ServerMsg receiveMsg = new ServerMsg(ServerMsgTypeEnum.ADD_CONTACT.getType(), new AddContactMsg(contactType, receiveRes, receiveSessionRes));
            sendToClient(receiveMsg, UserContactTypeEnum.USER.getType(), contactId);
        }
    }

    // 撤回消息
    public void recallMessage(ChatMessageRes chatMessage) {
        ServerMsg serverMsg = new ServerMsg(ServerMsgTypeEnum.RECALL_MESSAGE.getType(), chatMessage);
        sendToClient(serverMsg, chatMessage.getContactType(), chatMessage.getContactId());
    }

    // 群聊已解散
    public void dissolveGroup(String groupId, ChatMessageRes message) {
        ServerMsg serverMsg = new ServerMsg(ServerMsgTypeEnum.DISSOLVE_GROUP.getType(), message);
        // 发送消息
        sendToClient(serverMsg, UserContactTypeEnum.GROUP.getType(), groupId);
        // 删除对应ChannelGroup
        ChannelGroup group = GROUP_CHANNELS.remove(groupId);
        if (group != null) {
            group.clear();
        }
    }

    // 修改群聊信息
    public void updateGroup(String groupId, String sessionId, String groupName, List<ChatMessageRes> messageList) {
        JSONObject data = new JSONObject();
        data.set("groupId", groupId);
        data.set("sessionId", sessionId);
        data.set("groupName", groupName);
        data.set("messageList", messageList);
        ServerMsg serverMsg = new ServerMsg(ServerMsgTypeEnum.UPDATE_GROUP.getType(), data);
        // 通知群成员
        sendToClient(serverMsg, UserContactTypeEnum.GROUP.getType(), groupId);
    }

    /**
     * 发送消息到客户端
     *
     * @param message     消息内容
     * @param contactType 接收方类型
     * @param contactId   接收方id(用户/群聊)
     */
    private void sendToClient(ServerMsg message, Integer contactType, String contactId) {
        // 如果是单聊
        if (UserContactTypeEnum.USER.getType().equals(contactType)) {
            Channel channel = USER_CHANNELS.get(contactId);
            if (channel != null) {
                channel.writeAndFlush(new TextWebSocketFrame(JSONUtil.toJsonStr(message)));
            }
        } else if (UserContactTypeEnum.GROUP.getType().equals(contactType)) { // 如果是群聊
            ChannelGroup channelGroup = GROUP_CHANNELS.get(contactId);
            if (channelGroup != null) {
                channelGroup.writeAndFlush(new TextWebSocketFrame(JSONUtil.toJsonStr(message)));
            }
        }
    }
}
