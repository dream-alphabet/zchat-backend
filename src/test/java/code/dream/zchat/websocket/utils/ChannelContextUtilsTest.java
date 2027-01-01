package code.dream.zchat.websocket.utils;

import code.dream.zchat.mapper.ChatMessageMapper;
import code.dream.zchat.mapper.ChatSessionUserMapper;
import code.dream.zchat.mapper.UserContactMapper;
import code.dream.zchat.mapper.UserMapper;
import code.dream.zchat.utils.RedisUtils;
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
        when(redisUtils.getRtcLock("U8")).thenAnswer(inv -> {
            threadName.set(Thread.currentThread().getName());
            return null;
        });

        utils.removeChannel(channel);

        verify(redisUtils, timeout(2000)).getRtcLock("U8");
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
}
