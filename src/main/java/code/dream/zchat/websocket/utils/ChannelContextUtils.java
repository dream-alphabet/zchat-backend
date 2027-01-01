package code.dream.zchat.websocket.utils;

import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import code.dream.zchat.entity.enums.CallStatusEnum;
import code.dream.zchat.entity.enums.GroupStatusEnum;
import code.dream.zchat.entity.enums.UserContactTypeEnum;
import code.dream.zchat.entity.po.Group;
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
import io.netty.handler.codec.http.websocketx.CloseWebSocketFrame;
import io.netty.handler.codec.http.websocketx.TextWebSocketFrame;
import io.netty.channel.ChannelFutureListener;
import io.netty.util.AttributeKey;
import io.netty.util.concurrent.GlobalEventExecutor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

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
    // 连接握手时绑定的登录 token，退出时只允许关闭同一 token 的连接
    private static final AttributeKey<String> AUTH_TOKEN = AttributeKey.newInstance("authToken");
    // 明确由 logout/kick 关闭的连接，lastOffTime 已由关闭方写入，close 时不能再用更晚时间覆盖
    private static final AttributeKey<Boolean> LOGOUT_CLOSED = AttributeKey.newInstance("logoutClosed");
    // 连接最后一次收到客户端消息/心跳的时间，用于新登录踢掉失联连接时确定真实下线时间
    private static final AttributeKey<Long> LAST_ACTIVE_AT = AttributeKey.newInstance("lastActiveAt");
    /**
     * 用户id与channel的映射关系
     */
    private static final ConcurrentHashMap<String, Channel> USER_CHANNELS = new ConcurrentHashMap<>();
    /**
     * 群id与channelGroup的映射关系
     */
    private static final ConcurrentHashMap<String, ChannelGroup> GROUP_CHANNELS = new ConcurrentHashMap<>();
    // userId -> 已加入的群，断线时只清理自己所在的群，避免扫描全部活跃群；按 userId 维护，和 USER_CHANNELS 同一把锁
    private static final ConcurrentHashMap<String, java.util.Set<String>> CHANNEL_GROUPS = new ConcurrentHashMap<>();
    // 同一用户的连接替换/心跳清理串行化，避免旧连接清理删掉新连接心跳或写错下线时间；分段锁避免锁表随历史用户数增长
    private static final int LOCK_STRIPES = 64;
    private final Object[] USER_LOCKS = new Object[LOCK_STRIPES];
    {
        for (int i = 0; i < USER_LOCKS.length; i++) {
            USER_LOCKS[i] = new Object();
        }
    }
    // 握手后的群加载/未读统计放到有界线程池，避免数据库查询阻塞 Netty IO 线程
    private static final java.util.concurrent.ExecutorService INIT_EXECUTOR =
            new java.util.concurrent.ThreadPoolExecutor(
                    2, 4, 60L, java.util.concurrent.TimeUnit.SECONDS,
                    new java.util.concurrent.ArrayBlockingQueue<>(200),
                    r -> {
                        Thread t = new Thread(r, "ws-init");
                        t.setDaemon(true);
                        return t;
                    },
                    // 队列满时直接拒绝，由 addChannel 关闭连接让客户端重连，禁止在 Netty IO 线程跑 DB 初始化
                    new java.util.concurrent.ThreadPoolExecutor.AbortPolicy());

    private final RedisUtils redisUtils;
    private final UserMapper userMapper;
    private final UserContactMapper userContactMapper;
    private final ChatSessionUserMapper chatSessionUserMapper;
    private final ChatMessageMapper chatMessageMapper;
    private final GroupMapper groupMapper;

    /**
     * 将用户连接加入上下文
     *
     * @param channel 连接
     * @param userId  用户id
     */
    private Object userLock(String userId) {
        return USER_LOCKS[(userId.hashCode() & 0x7fffffff) % LOCK_STRIPES];
    }

    public java.util.concurrent.CompletableFuture<Void> addChannel(Channel channel, String userId) {
        // 设置连接的用户id
        channel.attr(USER_ID).set(userId);
        channel.attr(LAST_ACTIVE_AT).set(System.currentTimeMillis());
        // 将用户id与channel的映射关系存入map中（同一用户重连时关闭旧连接，避免旧连接关闭时误删新连接）
        Channel oldChannel;
        synchronized (userLock(userId)) {
            oldChannel = USER_CHANNELS.put(userId, channel);
        }
        if (oldChannel != null && oldChannel != channel && oldChannel.isActive()) {
            oldChannel.close();
        }
        // 群加载、最后登录时间、未读统计涉及多次 DB/Redis 查询，异步执行
        try {
            return java.util.concurrent.CompletableFuture.runAsync(() -> initChannel(userId, channel), INIT_EXECUTOR);
        } catch (java.util.concurrent.RejectedExecutionException e) {
            log.warn("WebSocket 初始化队列已满，关闭本次连接等待客户端重连, userId: {}", userId);
            channel.close();
            return java.util.concurrent.CompletableFuture.completedFuture(null);
        }
    }

    public static JSONObject parseRtcLock(String data) {
        try {
            return JSONUtil.parseObj(data);
        } catch (Exception e) {
            return null;
        }
    }

    // 当前连接是否仍是该用户的有效连接（防止异步初始化在断线后继续写状态）
    private boolean isCurrentChannel(String userId, Channel channel) {
        return channel.isActive() && USER_CHANNELS.get(userId) == channel;
    }

    private void cleanupHeartbeatAfterEarlyExit(String userId) {
        // 仅当没有新连接接管时才清理心跳，避免清掉重连新连接的在线状态
        synchronized (userLock(userId)) {
            if (USER_CHANNELS.get(userId) == null) {
                redisUtils.removeHeartbeat(userId);
            }
        }
    }

    // 客户端有效消息/心跳到达时刷新连接活跃时间
    public void markChannelActive(Channel channel) {
        channel.attr(LAST_ACTIVE_AT).set(System.currentTimeMillis());
    }

    public void bindAuthToken(Channel channel, String token) {
        channel.attr(AUTH_TOKEN).set(token);
    }

    // 异步初始化：加载群推送组、保存心跳、推送未读数量
    private void initChannel(String userId, Channel channel) {
        if (!isCurrentChannel(userId, channel)) {
            return;
        }
        try {
            // 查询用户加入且仍正常的群聊，避免已解散群在重连时重新创建推送组
            List<String> groupIds = userContactMapper.getActiveGroupIds(userId);
            if (!isCurrentChannel(userId, channel)) {
                return;
            }
            // getActiveGroupIds 已过滤解散群，这里直接按有效群加入，不再逐个查库
            for (String groupId : groupIds) {
                addToGroup(userId, groupId, true);
            }
            if (!isCurrentChannel(userId, channel)) {
                return;
            }
            // 二次确认成员关系：初始化期间退群/群解散可能已触发 removeFromGroup，避免把已失效的群又加回来
            java.util.Set<String> activeGroupsNow = new java.util.HashSet<>(userContactMapper.getActiveGroupIds(userId));
            if (!isCurrentChannel(userId, channel)) {
                return;
            }
            for (String groupId : groupIds) {
                if (!activeGroupsNow.contains(groupId)) {
                    removeFromGroup(userId, groupId);
                }
            }
            // 保存心跳；若期间连接已被替换/关闭，后面的复查会清掉心跳
            redisUtils.saveHeartbeat(userId);
            if (!isCurrentChannel(userId, channel)) {
                cleanupHeartbeatAfterEarlyExit(userId);
                return;
            }
            // 更新用户最后一次登录时间
            User updateUser = new User();
            updateUser.setUserId(userId);
            updateUser.setLastLoginTime(System.currentTimeMillis());
            userMapper.updateById(updateUser);
            if (!isCurrentChannel(userId, channel)) {
                return;
            }
            // 未读数统一由客户端带游标走 /chat/unread/sync，WS 不再推送未读批次
            log.info("用户id: {}连接成功", userId);
        } catch (Exception e) {
            log.error("初始化用户连接失败, userId: {}", userId, e);
        }
    }

    /**
     * 将用户加入ChannelGroup
     *
     * @param userId  用户id
     * @param groupId 群聊id
     */
    public void addToGroup(String userId, String groupId) {
        addToGroup(userId, groupId, false);
    }

    // groupVerified=true 时调用方已确认群仍正常，跳过状态查询（initChannel 里批量加群复用）
    private void addToGroup(String userId, String groupId, boolean groupVerified) {
        synchronized (userLock(userId)) {
            Channel channel = USER_CHANNELS.get(userId);
            if (channel == null || !channel.isActive()) {
                return;
            }
            // 群解散后迟到的异步初始化/加群回调不能再把 channel 加回推送组
            if (!groupVerified) {
                Group group = groupMapper.selectById(groupId);
                if (group == null || !GroupStatusEnum.NORMAL.getStatus().equals(group.getStatus())) {
                    return;
                }
            }
            // 在同一 key 的原子 compute 内创建组并添加 channel，避免与空组清理并发互删
            GROUP_CHANNELS.compute(groupId, (k, existing) -> {
                ChannelGroup channelGroup = existing != null
                        ? existing : new DefaultChannelGroup(GlobalEventExecutor.INSTANCE);
                channelGroup.add(channel);
                return channelGroup;
            });
            CHANNEL_GROUPS.computeIfAbsent(userId, k -> ConcurrentHashMap.newKeySet()).add(groupId);
        }
    }

    /**
     * 将用户从群聊推送组中移除
     * @param userId  用户id
     * @param groupId 群聊id
     */
    public void removeFromGroup(String userId, String groupId) {
        synchronized (userLock(userId)) {
            // 不依赖 USER_CHANNELS 是否存在：连接已关闭时也要把残留的群记录摘掉
            Channel channel = USER_CHANNELS.get(userId);
            if (channel != null) {
                GROUP_CHANNELS.computeIfPresent(groupId, (k, channelGroup) -> {
                    channelGroup.remove(channel);
                    return channelGroup.isEmpty() ? null : channelGroup;
                });
            }
            java.util.Set<String> groups = CHANNEL_GROUPS.get(userId);
            if (groups != null) {
                groups.remove(groupId);
                if (groups.isEmpty()) {
                    CHANNEL_GROUPS.remove(userId, groups);
                }
            }
        }
    }

    /**
     * 退出登录：关闭该用户当前连接并删除心跳，撤销推送通道
     */
    public void logout(String userId, String token) {
        closeCurrentChannel(userId, true, token);
    }

    /**
     * 新登录踢掉旧连接：只关闭连接，不把新登录时间写成 lastOffTime
     */
    public void kickOldChannel(String userId) {
        closeCurrentChannel(userId, false, null);
    }

    private void closeCurrentChannel(String userId, boolean explicitLogout, String requiredToken) {
        synchronized (userLock(userId)) {
            Channel channel = USER_CHANNELS.get(userId);
            if (channel != null) {
                // 迟到的旧 token 退出不能关闭新登录建立的连接
                if (requiredToken != null && !requiredToken.equals(channel.attr(AUTH_TOKEN).get())) {
                    return;
                }
                Boolean alreadyClosed = channel.attr(LOGOUT_CLOSED).get();
                channel.attr(LOGOUT_CLOSED).set(Boolean.TRUE);
                // 明确告知客户端登录态失效，前端收到 4001 后停止重连并回登录页
                channel.writeAndFlush(new CloseWebSocketFrame(4001, "logout"))
                        .addListener(ChannelFutureListener.CLOSE);
                // 已有明确退出时间时不能再次覆盖；新登录踢旧连接用旧连接最后活跃时间
                if (alreadyClosed == null) {
                    Long offlineTime = explicitLogout
                            ? System.currentTimeMillis() : channel.attr(LAST_ACTIVE_AT).get();
                    if (offlineTime != null) {
                        User updateLogout = new User();
                        updateLogout.setUserId(userId);
                        updateLogout.setLastOffTime(offlineTime);
                        userMapper.updateById(updateLogout);
                    }
                }
            }
            redisUtils.removeHeartbeat(userId);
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
        boolean offline;
        String rtcLockSnapshot = null;
        java.util.Set<String> groupIds = null;
        synchronized (userLock(userId)) {
            // 将用户id与channel的映射关系从map中移除（仅当仍是当前连接时才移除，避免误删新连接）
            boolean removed = USER_CHANNELS.remove(userId, channel);
            if (!removed) {
                return;
            }
            // 已有新连接接管时，旧连接的清理逻辑不能影响新连接的心跳和下线时间
            offline = USER_CHANNELS.get(userId) == null;
            if (offline) {
                // 心跳删除留在锁内，避免与重连连接的保存/清理交错留下脏心跳
                log.info("删除心跳: {}", userId);
                redisUtils.removeHeartbeat(userId);
                // logout 已记录退出时间时，关闭回调不能覆盖，否则退出后到达的消息会被当成已读
                if (channel.attr(LOGOUT_CLOSED).get() == null) {
                    User updateOffline = new User();
                    updateOffline.setUserId(userId);
                    updateOffline.setLastOffTime(System.currentTimeMillis());
                    userMapper.updateById(updateOffline);
                }
                // 在锁内快照旧通话锁：新连接无法插入 USER_CHANNELS，之后再按此快照比较删除
                rtcLockSnapshot = redisUtils.getRtcLock(userId);
            }
            // 只有 offline 才删 CHANNEL_GROUPS 条目，避免旧连接清理把新连接刚加入的群记录删掉；
            // 非 offline 时旧连接已被新连接替换，CHANNEL_GROUPS 属于新连接，不动它
            if (offline) {
                groupIds = CHANNEL_GROUPS.remove(userId);
            } else {
                // 旧连接被新连接替换时，它可能还留在群里；只从群推送组里摘掉这个旧 channel
                java.util.Set<String> groups = CHANNEL_GROUPS.get(userId);
                groupIds = groups == null ? null : new java.util.HashSet<>(groups);
            }
            // 同一把 userLock 内移除 channel，与 addToGroup 串行，避免旧连接的清理和加群交错
            if (groupIds != null) {
                for (String groupId : groupIds) {
                    GROUP_CHANNELS.computeIfPresent(groupId, (k, group) -> {
                        group.remove(channel);
                        return group.isEmpty() ? null : group;
                    });
                }
            }
        }
        if (!offline) {
            return;
        }
        // 按旧连接快照比较删除通话锁：既不会误删重连后的新通话锁，也不会因重连跳过而遗留旧锁
        if (StringTools.isEmpty(rtcLockSnapshot)) {
            return;
        }
        JSONObject rtcData = parseRtcLock(rtcLockSnapshot);
        if (rtcData == null) {
            return;
        }
        String sessionId = rtcData.getStr("sessionId");
        String contactId = rtcData.getStr("contactId");
        Long callMessageId = rtcData.getLong("callMessageId");
        String rtcStartTime = StringTools.isEmpty(sessionId)
                ? null
                : redisUtils.removeRtcStartTimeIfLockMatches(
                        userId, rtcLockSnapshot, sessionId, callMessageId);
        if (!StringTools.isEmpty(sessionId) && !StringTools.isEmpty(contactId)) {
            String contactLockData = redisUtils.getRtcLock(contactId);
            JSONObject contactLock = parseRtcLock(contactLockData);
            // 同一对好友的 sessionId/contactId 固定，还要比对本次通话消息 id，避免误删对方的新通话锁
            if (contactLock != null
                    && sessionId.equals(contactLock.getStr("sessionId"))
                    && userId.equals(contactLock.getStr("contactId"))
                    && (callMessageId == null || callMessageId.equals(contactLock.getLong("callMessageId")))) {
                redisUtils.rtcUnlockIfEquals(contactId, contactLockData);
            }
        }
        boolean selfUnlocked = redisUtils.rtcUnlockIfEquals(userId, rtcLockSnapshot);
        if (selfUnlocked && !StringTools.isEmpty(rtcStartTime)) {
            // 统计结束时间和通话状态
            JSONObject rtcStartTimeData = JSONUtil.parseObj(rtcStartTime);
            long startTime = rtcStartTimeData.getLong("startTime");
            rtcStartTimeData.set("duration", System.currentTimeMillis() - startTime);
            // 连接异常断开，记为异常挂断
            rtcStartTimeData.set("status", CallStatusEnum.ABNORMAL.getStatus());
            chatMessageMapper.updateMessageDataInSession(rtcStartTimeData.getLong("messageId"), sessionId, rtcStartTimeData.toString());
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

    // 只通知与该用户有关系的在线客户端（好友 + 同群成员）刷新头像/背景缓存
    public void broadcastProfileUpdate(String userId) {
        List<String> relatedUserIds = userContactMapper.getRelatedUserIds(userId);
        if (relatedUserIds == null || relatedUserIds.isEmpty()) {
            return;
        }
        JSONObject data = new JSONObject();
        data.set("userId", userId);
        ServerMsg msg = new ServerMsg(ServerMsgTypeEnum.PROFILE_UPDATE.getType(), data);
        for (String relatedUserId : relatedUserIds) {
            sendToClient(msg, UserContactTypeEnum.USER.getType(), relatedUserId);
        }
    }

    // 联系人/群聊被删除或退出，通知客户端清理本地联系人、会话和未读
    public void sendDeleteContact(String userId, String contactId, Integer contactType) {
        JSONObject data = new JSONObject();
        data.set("contactId", contactId);
        data.set("contactType", contactType);
        sendToClient(new ServerMsg(ServerMsgTypeEnum.DELETE_CONTACT.getType(), data),
                UserContactTypeEnum.USER.getType(), userId);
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
            for (Channel channel : group) {
                String userId = getUserId(channel);
                if (userId == null) {
                    continue;
                }
                java.util.Set<String> groups = CHANNEL_GROUPS.get(userId);
                if (groups != null) {
                    groups.remove(groupId);
                }
            }
            group.clear();
        }
    }

    // 修改群聊信息
    public void updateGroup(String groupId, String sessionId, String groupName, List<ChatMessageRes> messageList) {
        JSONObject data = new JSONObject();
        data.set("groupId", groupId);
        data.set("sessionId", sessionId);
        data.set("groupName", groupName == null ? "" : groupName);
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
