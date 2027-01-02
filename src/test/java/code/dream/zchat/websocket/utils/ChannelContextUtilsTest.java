package code.dream.zchat.websocket.utils;

import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import code.dream.zchat.entity.enums.CallStatusEnum;
import code.dream.zchat.entity.enums.MessageTypeEnum;
import code.dream.zchat.entity.enums.RTCSignalEnum;
import code.dream.zchat.entity.po.ChatMessage;
import code.dream.zchat.entity.res.contact.ContactApplyRes;
import code.dream.zchat.mapper.ChatMessageMapper;
import code.dream.zchat.mapper.ChatSessionUserMapper;
import code.dream.zchat.mapper.UserContactMapper;
import code.dream.zchat.mapper.UserMapper;
import code.dream.zchat.utils.RedisUtils;
import code.dream.zchat.websocket.entity.ServerMsgTypeEnum;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.codec.http.websocketx.TextWebSocketFrame;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ChannelContextUtilsTest {

    @Mock
    RedisUtils redisUtils;
    @Mock
    UserMapper userMapper;
    @Mock
    UserContactMapper userContactMapper;
    @Mock
    ChatSessionUserMapper chatSessionUserMapper;
    @Mock
    ChatMessageMapper chatMessageMapper;
    @Mock
    code.dream.zchat.mapper.GroupMapper groupMapper;

    ChannelContextUtils utils;

    @BeforeEach
    void setUp() {
        when(userContactMapper.getActiveGroupIds(anyString())).thenReturn(List.of());
        utils = new ChannelContextUtils(redisUtils, userMapper, userContactMapper, chatSessionUserMapper,
                chatMessageMapper, groupMapper);
    }

    // 新连接替换旧连接后，旧连接关闭时不得删除新连接的心跳
    @Test
    void oldChannelCloseKeepsNewChannelHeartbeat() {
        EmbeddedChannel oldChannel = new EmbeddedChannel();
        EmbeddedChannel newChannel = new EmbeddedChannel();
        utils.addChannel(oldChannel, "U1");
        utils.addChannel(newChannel, "U1");

        utils.removeChannel(oldChannel);

        verify(redisUtils, never()).removeHeartbeat("U1");
        verify(redisUtils, never()).removeHeartbeatIfMatches(eq("U1"), anyString());
        newChannel.finishAndReleaseAll();
        oldChannel.finishAndReleaseAll();
    }

    // 当前连接关闭时删除心跳并清理通话锁
    @Test
    void currentChannelCloseRemovesHeartbeat() {
        EmbeddedChannel channel = new EmbeddedChannel();
        utils.addChannel(channel, "U2");

        utils.removeChannel(channel);

        // 异步 initChannel 可能在 removeChannel 之后补存并清理一次心跳，这里只要求至少按连接清理过一次
        verify(redisUtils, timeout(2000).atLeastOnce()).removeHeartbeatIfMatches(eq("U2"), anyString());
        channel.finishAndReleaseAll();
    }

    // 离线退出登录不应重置下线时间，否则待读消息会被当成已读
    @Test
    void logoutWithoutChannelDoesNotHideOfflineMessages() {
        utils.logout("U9", "T9");

        verify(userMapper, never()).updateById(any(code.dream.zchat.entity.po.User.class));
        verify(redisUtils, never()).removeHeartbeat("U9");
        verify(redisUtils, never()).removeHeartbeatIfMatches(anyString(), anyString());
        verify(redisUtils).removeHeartbeatIfTokenMatches("U9", "T9");
    }

    // 退出登录已写入下线时间，随后连接关闭不能再用更晚时间覆盖
    @Test
    void logoutThenCloseDoesNotOverwriteLastOffTime() throws Exception {
        EmbeddedChannel channel = new EmbeddedChannel();
        utils.bindAuthToken(channel, "T3");
        utils.addChannel(channel, "U3").join();
        clearInvocations(userMapper);

        utils.logout("U3", "T3");
        utils.removeChannel(channel);
        Thread.sleep(300);

        verify(userMapper, times(1)).updateById(any(code.dream.zchat.entity.po.User.class));
        channel.finishAndReleaseAll();
    }

    // 新登录踢旧连接写入旧连接最后活跃时间，不写新登录时间
    @Test
    void kickOldChannelWritesLastActiveTime() throws Exception {
        EmbeddedChannel channel = new EmbeddedChannel();
        utils.addChannel(channel, "U4").join();
        long before = System.currentTimeMillis();
        utils.markChannelActive(channel);
        long after = System.currentTimeMillis();
        clearInvocations(userMapper);

        utils.kickOldChannel("U4");
        utils.removeChannel(channel);
        Thread.sleep(300);

        ArgumentCaptor<code.dream.zchat.entity.po.User> captor =
                ArgumentCaptor.forClass(code.dream.zchat.entity.po.User.class);
        verify(userMapper, times(1)).updateById(captor.capture());
        assertThat(captor.getValue().getLastOffTime()).isBetween(before, after);
        channel.finishAndReleaseAll();
    }

    // 已明确退出后重复踢连接不能覆盖退出时间
    @Test
    void kickAfterLogoutDoesNotOverwriteOfflineTime() throws Exception {
        EmbeddedChannel channel = new EmbeddedChannel();
        utils.bindAuthToken(channel, "T5");
        utils.addChannel(channel, "U5").join();
        utils.logout("U5", "T5");
        clearInvocations(userMapper);

        utils.kickOldChannel("U5");
        utils.removeChannel(channel);
        Thread.sleep(300);

        verify(userMapper, never()).updateById(any(code.dream.zchat.entity.po.User.class));
        channel.finishAndReleaseAll();
    }

    @Test
    void logoutWithStaleTokenKeepsCurrentChannel() {
        EmbeddedChannel channel = new EmbeddedChannel();
        utils.bindAuthToken(channel, "new-token");
        utils.addChannel(channel, "U6").join();
        clearInvocations(redisUtils, userMapper);

        utils.logout("U6", "old-token");

        assertThat(channel.isOpen()).isTrue();
        verify(redisUtils, never()).removeHeartbeat("U6");
        verify(redisUtils, never()).removeHeartbeatIfMatches(anyString(), anyString());
        verify(userMapper, never()).updateById(any(code.dream.zchat.entity.po.User.class));
        channel.finishAndReleaseAll();
    }

    // 头像/背景更新只推给与该用户有关系（好友/同群）的在线用户
    @Test
    void profileUpdateOnlySentToRelatedOnlineUsers() {
        EmbeddedChannel friend = new EmbeddedChannel();
        EmbeddedChannel stranger = new EmbeddedChannel();
        utils.addChannel(friend, "U2").join();
        utils.addChannel(stranger, "U3").join();
        when(userContactMapper.getRelatedUserIds("U1")).thenReturn(List.of("U2"));

        utils.broadcastProfileUpdate("U1");

        Object sent = friend.readOutbound();
        assertThat(sent instanceof TextWebSocketFrame).isTrue();
        if (sent instanceof TextWebSocketFrame frame) {
            assertThat(frame.text()).contains("\"userId\":\"U1\"");
        }
        Object strangerSent = stranger.readOutbound();
        assertThat(strangerSent).isNull();
        friend.finishAndReleaseAll();
        stranger.finishAndReleaseAll();
    }

    @Test
    void contactApplySentToEachExplicitReceiverOnce() {
        EmbeddedChannel owner = new EmbeddedChannel();
        EmbeddedChannel admin = new EmbeddedChannel();
        EmbeddedChannel stranger = new EmbeddedChannel();
        utils.addChannel(owner, "U1").join();
        utils.addChannel(admin, "U2").join();
        utils.addChannel(stranger, "U3").join();
        ContactApplyRes apply = new ContactApplyRes();
        apply.setApplyId(9);
        apply.setApplyUserId("U9");
        apply.setReceiveUserId("U1");
        apply.setContactType(1);
        apply.setContactId("G1");

        utils.sendContactApply(apply, List.of("U1", "U2", "U1", " "));

        Object ownerSent = owner.readOutbound();
        assertThat(ownerSent).isInstanceOf(TextWebSocketFrame.class);
        assertThat(((TextWebSocketFrame) ownerSent).text()).contains("contactApply").contains("\"applyId\":9");
        Object adminSent = admin.readOutbound();
        assertThat(adminSent).isInstanceOf(TextWebSocketFrame.class);
        assertThat(((TextWebSocketFrame) adminSent).text()).contains("\"applyId\":9");
        Object adminExtra = admin.readOutbound();
        Object strangerSent = stranger.readOutbound();
        assertThat(adminExtra).isNull();
        assertThat(strangerSent).isNull();
        owner.finishAndReleaseAll();
        admin.finishAndReleaseAll();
        stranger.finishAndReleaseAll();
    }

    // 群解散后迟到的 addToGroup 不能把连接重新加回群推送组
    @Test
    void addToGroupAfterDissolveIgnored() {
        when(userContactMapper.getActiveGroupIds(anyString())).thenReturn(List.of());
        code.dream.zchat.entity.po.Group dissolved = new code.dream.zchat.entity.po.Group();
        dissolved.setGroupId("G1");
        dissolved.setStatus(code.dream.zchat.entity.enums.GroupStatusEnum.DISSOLVE.getStatus());
        when(groupMapper.selectById("G1")).thenReturn(dissolved);
        code.dream.zchat.entity.po.Group normalG2 = new code.dream.zchat.entity.po.Group();
        normalG2.setGroupId("G2");
        normalG2.setStatus(code.dream.zchat.entity.enums.GroupStatusEnum.NORMAL.getStatus());
        when(groupMapper.selectById("G2")).thenReturn(normalG2);

        EmbeddedChannel channel = new EmbeddedChannel();
        utils.addChannel(channel, "U1");
        utils.addToGroup("U1", "G1");

        // 群已解散，不能收到群推送
        utils.updateGroup("G1", "s1", "name", List.of());
        Object out = channel.readOutbound();
        assertThat(out).isNull();
        channel.finishAndReleaseAll();
    }

    // 没有活动连接时调用 removeFromGroup 也不能崩（历史连接已断开后再清理群记录）
    @Test
    void removeFromGroupWithoutActiveChannelDoesNotThrow() {
        code.dream.zchat.entity.po.Group normalG2 = new code.dream.zchat.entity.po.Group();
        normalG2.setGroupId("G2");
        normalG2.setStatus(code.dream.zchat.entity.enums.GroupStatusEnum.NORMAL.getStatus());
        when(groupMapper.selectById("G2")).thenReturn(normalG2);
        EmbeddedChannel channel = new EmbeddedChannel();
        utils.addChannel(channel, "U1");
        utils.addToGroup("U1", "G2");

        utils.removeChannel(channel);
        utils.removeFromGroup("U1", "G2");
        utils.removeFromGroup("U1", "G2");

        channel.finishAndReleaseAll();
    }

    // 断线清理读取通话锁放到异步线程，不能在 Netty 调用线程同步读 Redis
    @Test
    void removeChannelReadsRtcLockInAsyncWorker() throws Exception {
        EmbeddedChannel channel = new EmbeddedChannel();
        utils.addChannel(channel, "U8").join();
        java.util.concurrent.atomic.AtomicReference<String> threadName =
                new java.util.concurrent.atomic.AtomicReference<>();
        CountDownLatch lockRead = new CountDownLatch(1);
        when(redisUtils.getRtcLock("U8")).thenAnswer(inv -> {
            threadName.set(Thread.currentThread().getName());
            lockRead.countDown();
            return null;
        });

        utils.removeChannel(channel);

        assertThat(lockRead.await(2, TimeUnit.SECONDS)).isTrue();
        verify(redisUtils).getRtcLock("U8");
        assertThat(threadName.get()).startsWith("ws-cleanup");
        channel.finishAndReleaseAll();
    }

    // 离线清理在 Redis 中阻塞时，新连接 addChannel 不能被同一把用户锁拖住
    @Test
    void addChannelNotBlockedByCleanupRedisIo() throws Exception {
        java.util.concurrent.CountDownLatch entered = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        when(redisUtils.getRtcLock("U10")).thenAnswer(inv -> {
            entered.countDown();
            release.await(2, java.util.concurrent.TimeUnit.SECONDS);
            return null;
        });
        EmbeddedChannel oldChannel = new EmbeddedChannel();
        EmbeddedChannel newChannel = new EmbeddedChannel();
        try {
            utils.addChannel(oldChannel, "U10").join();
            utils.removeChannel(oldChannel);
            assertThat(entered.await(2, java.util.concurrent.TimeUnit.SECONDS)).isTrue();

            // 清理线程正卡在 Redis 调用，新连接仍应立即完成映射写入
            long start = System.nanoTime();
            utils.addChannel(newChannel, "U10").join();
            long elapsedMs = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            assertThat(elapsedMs).isLessThan(1000L);
        } finally {
            release.countDown();
            oldChannel.finishAndReleaseAll();
            newChannel.finishAndReleaseAll();
        }
    }

    // 清理任务被延迟时，下线时间仍应记录真实断开时刻，不能把期间收到的消息算成已读
    @Test
    void offlineCleanupUsesDisconnectTimeWhenDelayed() throws Exception {
        java.util.concurrent.CountDownLatch entered = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        when(redisUtils.getRtcLock("U11")).thenAnswer(inv -> {
            entered.countDown();
            release.await(2, java.util.concurrent.TimeUnit.SECONDS);
            return null;
        });
        EmbeddedChannel channel = new EmbeddedChannel();
        try {
            utils.addChannel(channel, "U11").join();
            clearInvocations(userMapper);
            long before = System.currentTimeMillis();
            utils.removeChannel(channel);
            long afterRemove = System.currentTimeMillis();
            assertThat(entered.await(2, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            Thread.sleep(120);
            release.countDown();

            ArgumentCaptor<code.dream.zchat.entity.po.User> captor =
                    ArgumentCaptor.forClass(code.dream.zchat.entity.po.User.class);
            verify(userMapper, timeout(2000)).updateById(captor.capture());
            assertThat(captor.getValue().getLastOffTime()).isBetween(before, afterRemove);
        } finally {
            release.countDown();
            channel.finishAndReleaseAll();
        }
    }

    // 同一 token 重连也必须生成不同的心跳值，旧连接条件删除不能删到新连接心跳
    @Test
    void sameTokenChannelsUseDistinctHeartbeatValues() {
        EmbeddedChannel oldChannel = new EmbeddedChannel();
        EmbeddedChannel newChannel = new EmbeddedChannel();
        utils.bindAuthToken(oldChannel, "same-token");
        utils.bindAuthToken(newChannel, "same-token");
        try {
            utils.refreshHeartbeat(oldChannel, "U16");
            utils.refreshHeartbeat(newChannel, "U16");

            ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
            verify(redisUtils, times(2)).saveHeartbeat(eq("U16"), captor.capture(), anyLong());
            assertThat(captor.getAllValues()).hasSize(2);
            assertThat(captor.getAllValues().get(0))
                    .isNotEqualTo(captor.getAllValues().get(1));
        } finally {
            oldChannel.finishAndReleaseAll();
            newChannel.finishAndReleaseAll();
        }
    }

    // 连接加入映射表时同步写心跳，且后加入连接的代次更大，迟到旧写入不会覆盖新连接
    @Test
    void addChannelWritesHeartbeatWithIncreasingGeneration() {
        EmbeddedChannel oldChannel = new EmbeddedChannel();
        EmbeddedChannel newChannel = new EmbeddedChannel();
        try {
            long beforeMillis = System.currentTimeMillis();
            utils.addChannel(oldChannel, "U17").join();
            utils.addChannel(newChannel, "U17").join();

            ArgumentCaptor<String> valueCaptor = ArgumentCaptor.forClass(String.class);
            ArgumentCaptor<Long> generationCaptor = ArgumentCaptor.forClass(Long.class);
            verify(redisUtils, times(2)).saveHeartbeat(eq("U17"), valueCaptor.capture(), generationCaptor.capture());
            assertThat(valueCaptor.getAllValues().get(0))
                    .isNotEqualTo(valueCaptor.getAllValues().get(1));
            assertThat(generationCaptor.getAllValues().get(1))
                    .isGreaterThan(generationCaptor.getAllValues().get(0));
            // 代次随真实时间增长，后端重启后新进程的代次也会大于旧进程写入 Redis 的代次
            assertThat(generationCaptor.getAllValues().get(0)).isGreaterThanOrEqualTo(beforeMillis * 1000L);
        } finally {
            oldChannel.finishAndReleaseAll();
            newChannel.finishAndReleaseAll();
        }
    }

    // 响铃阶段掉线：写入未接通终态，并把 callEnd 推给仍在响铃的对端
    @Test
    void offlineCleanupEndsRingingCallAndNotifiesPeer() throws Exception {
        String lockU20 = "{\"sessionId\":\"s1\",\"contactId\":\"U21\",\"callMessageId\":76}";
        String lockU21 = "{\"sessionId\":\"s1\",\"contactId\":\"U20\",\"callMessageId\":76}";
        when(redisUtils.getRtcLock("U20")).thenReturn(lockU20);
        when(redisUtils.getRtcLock("U21")).thenReturn(lockU21);
        when(redisUtils.rtcUnlockIfEquals(anyString(), anyString())).thenReturn(true);
        when(chatMessageMapper.selectById(76L)).thenReturn(callMessage(76L, "s1", "U20", "U21", null));
        when(chatMessageMapper.updateMessageDataIfUnfinished(eq(76L), eq("s1"), anyString())).thenReturn(1);

        EmbeddedChannel caller = new EmbeddedChannel();
        EmbeddedChannel peer = new EmbeddedChannel();
        try {
            utils.addChannel(peer, "U21").join();
            utils.addChannel(caller, "U20").join();
            utils.removeChannel(caller);

            ArgumentCaptor<String> dataCaptor = ArgumentCaptor.forClass(String.class);
            verify(chatMessageMapper, timeout(2000))
                    .updateMessageDataIfUnfinished(eq(76L), eq("s1"), dataCaptor.capture());
            JSONObject data = JSONUtil.parseObj(dataCaptor.getValue());
            assertThat(data.getInt("status")).isEqualTo(CallStatusEnum.REJECT.getStatus());
            assertThat(data.get("duration")).isNull();

            TextWebSocketFrame frame = awaitOutbound(peer);
            assertThat(frame).isNotNull();
            JSONObject server = JSONUtil.parseObj(frame.text());
            frame.release();
            assertThat(server.getStr("type")).isEqualTo(ServerMsgTypeEnum.CHAT.getType());
            JSONObject msg = server.getJSONObject("msg");
            assertThat(msg.getStr("sessionId")).isEqualTo("s1");
            assertThat(msg.getInt("messageType")).isEqualTo(MessageTypeEnum.RTC_SIGNAL.getType());
            assertThat(msg.getStr("sendUserId")).isEqualTo("U20");
            assertThat(msg.getStr("contactId")).isEqualTo("U21");
            JSONObject signal = JSONUtil.parseObj(msg.getStr("messageContent"));
            assertThat(signal.getStr("type")).isEqualTo(RTCSignalEnum.CALL_END.getType());
            assertThat(signal.getJSONObject("data").getLong("messageId")).isEqualTo(76L);
            assertThat(JSONUtil.parseObj(msg.getStr("data")).getInt("status"))
                    .isEqualTo(CallStatusEnum.REJECT.getStatus());
        } finally {
            caller.finishAndReleaseAll();
            peer.finishAndReleaseAll();
        }
    }

    // 接通后掉线：记录异常终态和时长，并通知对端
    @Test
    void offlineCleanupFinishesConnectedCallAndNotifiesPeer() throws Exception {
        String lockU20 = "{\"sessionId\":\"s1\",\"contactId\":\"U21\",\"callMessageId\":76}";
        String lockU21 = "{\"sessionId\":\"s1\",\"contactId\":\"U20\",\"callMessageId\":76}";
        when(redisUtils.getRtcLock("U20")).thenReturn(lockU20);
        when(redisUtils.getRtcLock("U21")).thenReturn(lockU21);
        when(redisUtils.removeRtcStartTimeIfLockMatches("U20", lockU20, "s1", 76L))
                .thenReturn("{\"messageId\":76,\"startTime\":" + (System.currentTimeMillis() - 5000) + "}");
        when(redisUtils.rtcUnlockIfEquals(anyString(), anyString())).thenReturn(true);
        when(chatMessageMapper.selectById(76L)).thenReturn(callMessage(76L, "s1", "U20", "U21", null));
        when(chatMessageMapper.updateMessageDataIfUnfinished(eq(76L), eq("s1"), anyString())).thenReturn(1);

        EmbeddedChannel caller = new EmbeddedChannel();
        EmbeddedChannel peer = new EmbeddedChannel();
        try {
            utils.addChannel(peer, "U21").join();
            utils.addChannel(caller, "U20").join();
            utils.removeChannel(caller);

            ArgumentCaptor<String> dataCaptor = ArgumentCaptor.forClass(String.class);
            verify(chatMessageMapper, timeout(2000))
                    .updateMessageDataIfUnfinished(eq(76L), eq("s1"), dataCaptor.capture());
            JSONObject data = JSONUtil.parseObj(dataCaptor.getValue());
            assertThat(data.getInt("status")).isEqualTo(CallStatusEnum.ABNORMAL.getStatus());
            assertThat(data.getLong("duration")).isGreaterThanOrEqualTo(5000L);

            TextWebSocketFrame frame = awaitOutbound(peer);
            assertThat(frame).isNotNull();
            JSONObject msg = JSONUtil.parseObj(frame.text()).getJSONObject("msg");
            frame.release();
            JSONObject signal = JSONUtil.parseObj(msg.getStr("messageContent"));
            assertThat(signal.getStr("type")).isEqualTo(RTCSignalEnum.CALL_END.getType());
            assertThat(signal.getJSONObject("data").getBool("abnormal")).isTrue();
            assertThat(JSONUtil.parseObj(msg.getStr("data")).getInt("status"))
                    .isEqualTo(CallStatusEnum.ABNORMAL.getStatus());
        } finally {
            caller.finishAndReleaseAll();
            peer.finishAndReleaseAll();
        }
    }

    // 对端已写入终态时，离线清理不能覆盖，推送仍带已提交的数据
    @Test
    void offlineCleanupDoesNotOverwriteFinishedCall() throws Exception {
        String lockU20 = "{\"sessionId\":\"s1\",\"contactId\":\"U21\",\"callMessageId\":76}";
        String lockU21 = "{\"sessionId\":\"s1\",\"contactId\":\"U20\",\"callMessageId\":76}";
        when(redisUtils.getRtcLock("U20")).thenReturn(lockU20);
        when(redisUtils.getRtcLock("U21")).thenReturn(lockU21);
        when(redisUtils.removeRtcStartTimeIfLockMatches("U20", lockU20, "s1", 76L))
                .thenReturn("{\"messageId\":76,\"startTime\":1000}");
        when(redisUtils.rtcUnlockIfEquals(anyString(), anyString())).thenReturn(true);
        when(chatMessageMapper.selectById(76L)).thenReturn(
                callMessage(76L, "s1", "U20", "U21", "{\"status\":1,\"duration\":9000}"));

        EmbeddedChannel caller = new EmbeddedChannel();
        EmbeddedChannel peer = new EmbeddedChannel();
        try {
            utils.addChannel(peer, "U21").join();
            utils.addChannel(caller, "U20").join();
            utils.removeChannel(caller);

            TextWebSocketFrame frame = awaitOutbound(peer);
            assertThat(frame).isNotNull();
            JSONObject msg = JSONUtil.parseObj(frame.text()).getJSONObject("msg");
            frame.release();
            JSONObject pushed = JSONUtil.parseObj(msg.getStr("data"));
            assertThat(pushed.getInt("status")).isEqualTo(CallStatusEnum.NORMAL.getStatus());
            assertThat(pushed.getInt("duration")).isEqualTo(9000);
            verify(chatMessageMapper, never()).updateMessageDataIfUnfinished(anyLong(), anyString(), anyString());
            verify(chatMessageMapper, never()).updateMessageDataInSession(anyLong(), anyString(), anyString());
        } finally {
            caller.finishAndReleaseAll();
            peer.finishAndReleaseAll();
        }
    }

    // 条件更新未命中（对端刚写入终态）时，离线清理应重读最新状态并推送
    @Test
    void offlineCleanupPushesConcurrentFinishedCall() throws Exception {
        String lockU20 = "{\"sessionId\":\"s1\",\"contactId\":\"U21\",\"callMessageId\":76}";
        String lockU21 = "{\"sessionId\":\"s1\",\"contactId\":\"U20\",\"callMessageId\":76}";
        when(redisUtils.getRtcLock("U20")).thenReturn(lockU20);
        when(redisUtils.getRtcLock("U21")).thenReturn(lockU21);
        when(redisUtils.rtcUnlockIfEquals(anyString(), anyString())).thenReturn(true);
        when(chatMessageMapper.selectById(76L)).thenReturn(
                callMessage(76L, "s1", "U20", "U21", null),
                callMessage(76L, "s1", "U20", "U21", "{\"status\":1,\"duration\":9000}"));
        when(chatMessageMapper.updateMessageDataIfUnfinished(eq(76L), eq("s1"), anyString())).thenReturn(0);

        EmbeddedChannel caller = new EmbeddedChannel();
        EmbeddedChannel peer = new EmbeddedChannel();
        try {
            utils.addChannel(peer, "U21").join();
            utils.addChannel(caller, "U20").join();
            utils.removeChannel(caller);

            TextWebSocketFrame frame = awaitOutbound(peer);
            assertThat(frame).isNotNull();
            JSONObject msg = JSONUtil.parseObj(frame.text()).getJSONObject("msg");
            frame.release();
            JSONObject pushed = JSONUtil.parseObj(msg.getStr("data"));
            assertThat(pushed.getInt("status")).isEqualTo(CallStatusEnum.NORMAL.getStatus());
            assertThat(pushed.getInt("duration")).isEqualTo(9000);
            verify(chatMessageMapper).updateMessageDataIfUnfinished(eq(76L), eq("s1"), anyString());
            verify(chatMessageMapper, never()).updateMessageDataInSession(anyLong(), anyString(), anyString());
        } finally {
            caller.finishAndReleaseAll();
            peer.finishAndReleaseAll();
        }
    }

    // 断线清理抢先执行时，通话消息可能尚未提交；重试读到后仍要写入终态并通知对端
    @Test
    void offlineCleanupRetriesUntilCallMessageVisible() throws Exception {
        String lockU20 = "{\"sessionId\":\"s1\",\"contactId\":\"U21\",\"callMessageId\":76}";
        String lockU21 = "{\"sessionId\":\"s1\",\"contactId\":\"U20\",\"callMessageId\":76}";
        when(redisUtils.getRtcLock("U20")).thenReturn(lockU20);
        when(redisUtils.getRtcLock("U21")).thenReturn(lockU21);
        when(redisUtils.rtcUnlockIfEquals(anyString(), anyString())).thenReturn(true);
        when(chatMessageMapper.selectById(76L)).thenReturn(
                null, callMessage(76L, "s1", "U20", "U21", null));
        when(chatMessageMapper.updateMessageDataIfUnfinished(eq(76L), eq("s1"), anyString())).thenReturn(1);

        EmbeddedChannel caller = new EmbeddedChannel();
        EmbeddedChannel peer = new EmbeddedChannel();
        try {
            utils.addChannel(peer, "U21").join();
            utils.addChannel(caller, "U20").join();
            utils.removeChannel(caller);

            ArgumentCaptor<String> dataCaptor = ArgumentCaptor.forClass(String.class);
            verify(chatMessageMapper, timeout(2000))
                    .updateMessageDataIfUnfinished(eq(76L), eq("s1"), dataCaptor.capture());
            JSONObject data = JSONUtil.parseObj(dataCaptor.getValue());
            assertThat(data.getInt("status")).isEqualTo(CallStatusEnum.REJECT.getStatus());
            verify(chatMessageMapper, timeout(2000).times(2)).selectById(76L);

            TextWebSocketFrame frame = awaitOutbound(peer);
            assertThat(frame).isNotNull();
            JSONObject msg = JSONUtil.parseObj(frame.text()).getJSONObject("msg");
            frame.release();
            JSONObject signal = JSONUtil.parseObj(msg.getStr("messageContent"));
            assertThat(signal.getStr("type")).isEqualTo(RTCSignalEnum.CALL_END.getType());
            assertThat(JSONUtil.parseObj(msg.getStr("data")).getInt("status"))
                    .isEqualTo(CallStatusEnum.REJECT.getStatus());
        } finally {
            caller.finishAndReleaseAll();
            peer.finishAndReleaseAll();
        }
    }

    private ChatMessage callMessage(Long id, String sessionId, String sender, String contact, String data) {
        ChatMessage message = new ChatMessage();
        message.setMessageId(id);
        message.setSessionId(sessionId);
        message.setMessageType(MessageTypeEnum.VIDEO_CALL.getType());
        message.setMessageContent("视频通话");
        message.setSendUserId(sender);
        message.setContactId(contact);
        message.setContactType(0);
        message.setSendTime(1L);
        message.setStatus(1);
        message.setData(data);
        return message;
    }

    private TextWebSocketFrame awaitOutbound(EmbeddedChannel channel) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 2000;
        while (System.currentTimeMillis() < deadline) {
            channel.runPendingTasks();
            Object out = channel.readOutbound();
            if (out instanceof TextWebSocketFrame frame) {
                return frame;
            }
            Thread.sleep(10);
        }
        return null;
    }
}
