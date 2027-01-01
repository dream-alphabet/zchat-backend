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
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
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
        newChannel.finishAndReleaseAll();
        oldChannel.finishAndReleaseAll();
    }

    // 当前连接关闭时删除心跳并清理通话锁
    @Test
    void currentChannelCloseRemovesHeartbeat() {
        EmbeddedChannel channel = new EmbeddedChannel();
        utils.addChannel(channel, "U2");

        utils.removeChannel(channel);

        // 异步 initChannel 可能在 removeChannel 之后补存并清理一次心跳，这里只要求至少清理过一次
        verify(redisUtils, atLeastOnce()).removeHeartbeat("U2");
        channel.finishAndReleaseAll();
    }

    // 离线退出登录不应重置下线时间，否则待读消息会被当成已读
    @Test
    void logoutWithoutChannelDoesNotHideOfflineMessages() {
        utils.logout("U9", "T9");

        verify(userMapper, never()).updateById(any(code.dream.zchat.entity.po.User.class));
    }

    // 退出登录已写入下线时间，随后连接关闭不能再用更晚时间覆盖
    @Test
    void logoutThenCloseDoesNotOverwriteLastOffTime() {
        EmbeddedChannel channel = new EmbeddedChannel();
        utils.bindAuthToken(channel, "T3");
        utils.addChannel(channel, "U3").join();
        clearInvocations(userMapper);

        utils.logout("U3", "T3");
        utils.removeChannel(channel);

        verify(userMapper, times(1)).updateById(any(code.dream.zchat.entity.po.User.class));
        channel.finishAndReleaseAll();
    }

    // 新登录踢旧连接写入旧连接最后活跃时间，不写新登录时间
    @Test
    void kickOldChannelWritesLastActiveTime() {
        EmbeddedChannel channel = new EmbeddedChannel();
        utils.addChannel(channel, "U4").join();
        long before = System.currentTimeMillis();
        utils.markChannelActive(channel);
        long after = System.currentTimeMillis();
        clearInvocations(userMapper);

        utils.kickOldChannel("U4");
        utils.removeChannel(channel);

        ArgumentCaptor<code.dream.zchat.entity.po.User> captor =
                ArgumentCaptor.forClass(code.dream.zchat.entity.po.User.class);
        verify(userMapper, times(1)).updateById(captor.capture());
        assertThat(captor.getValue().getLastOffTime()).isBetween(before, after);
        channel.finishAndReleaseAll();
    }

    // 已明确退出后重复踢连接不能覆盖退出时间
    @Test
    void kickAfterLogoutDoesNotOverwriteOfflineTime() {
        EmbeddedChannel channel = new EmbeddedChannel();
        utils.bindAuthToken(channel, "T5");
        utils.addChannel(channel, "U5").join();
        utils.logout("U5", "T5");
        clearInvocations(userMapper);

        utils.kickOldChannel("U5");
        utils.removeChannel(channel);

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
}
