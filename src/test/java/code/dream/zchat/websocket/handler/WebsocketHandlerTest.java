package code.dream.zchat.websocket.handler;

import code.dream.zchat.utils.RedisUtils;
import code.dream.zchat.websocket.utils.ChannelContextUtils;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.codec.http.DefaultHttpHeaders;
import io.netty.handler.codec.http.HttpHeaders;
import io.netty.handler.codec.http.websocketx.CloseWebSocketFrame;
import io.netty.handler.codec.http.websocketx.TextWebSocketFrame;
import io.netty.handler.codec.http.websocketx.WebSocketServerProtocolHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class WebsocketHandlerTest {
    @Mock
    ChannelContextUtils channelContextUtils;
    @Mock
    RedisUtils redisUtils;

    WebsocketHandler handler;

    @BeforeEach
    void setUp() {
        handler = new WebsocketHandler(channelContextUtils, redisUtils);
    }

    private WebSocketServerProtocolHandler.HandshakeComplete handshake(String uri, String token) {
        HttpHeaders headers = new DefaultHttpHeaders();
        if (token != null) {
            headers.set("token", token);
        }
        return new WebSocketServerProtocolHandler.HandshakeComplete(uri, headers, null);
    }

    private CloseWebSocketFrame readClose(EmbeddedChannel channel) {
        Object outbound = channel.readOutbound();
        assertThat(outbound).isInstanceOf(CloseWebSocketFrame.class);
        return (CloseWebSocketFrame) outbound;
    }

    @Test
    void handshakeWithoutTokenClosesWith4001() {
        EmbeddedChannel channel = new EmbeddedChannel(handler);

        channel.pipeline().fireUserEventTriggered(handshake("/ws", null));

        assertThat(readClose(channel).statusCode()).isEqualTo(4001);
        verify(channelContextUtils, never()).addChannel(any(), anyString());
        channel.finishAndReleaseAll();
    }

    @Test
    void handshakeWithRevokedTokenClosesWith4001() {
        when(redisUtils.getUserInfo("bad")).thenReturn(null);
        EmbeddedChannel channel = new EmbeddedChannel(handler);

        channel.pipeline().fireUserEventTriggered(handshake("/ws", "bad"));

        assertThat(readClose(channel).statusCode()).isEqualTo(4001);
        verify(channelContextUtils, never()).addChannel(any(), anyString());
        channel.finishAndReleaseAll();
    }

    @Test
    void validQueryTokenAndHeartbeatWork() {
        when(redisUtils.getUserInfo("t1")).thenReturn("{\"userId\":\"U1\"}");
        EmbeddedChannel channel = new EmbeddedChannel(handler);
        when(channelContextUtils.getUserId(channel)).thenReturn("U1");

        channel.pipeline().fireUserEventTriggered(handshake("/ws?token=t1", null));
        verify(channelContextUtils).bindAuthToken(channel, "t1");
        verify(channelContextUtils).addChannel(channel, "U1");

        channel.writeInbound(new TextWebSocketFrame("heartbeat"));
        Object reply = channel.readOutbound();
        assertThat(reply).isInstanceOf(TextWebSocketFrame.class);
        assertThat(((TextWebSocketFrame) reply).text()).isEqualTo("heartbeat");
        verify(channelContextUtils).refreshHeartbeat(channel, "U1");
        channel.finishAndReleaseAll();
    }

    @Test
    void heartbeatAfterTokenRevokedClosesWith4001() {
        when(redisUtils.getUserInfo("t1")).thenReturn("{\"userId\":\"U1\"}", (String) null);
        EmbeddedChannel channel = new EmbeddedChannel(handler);
        when(channelContextUtils.getUserId(channel)).thenReturn("U1");

        channel.pipeline().fireUserEventTriggered(handshake("/ws", "t1"));
        channel.writeInbound(new TextWebSocketFrame("heartbeat"));

        assertThat(readClose(channel).statusCode()).isEqualTo(4001);
        verify(channelContextUtils, never()).refreshHeartbeat(any(), anyString());
        channel.finishAndReleaseAll();
    }

    @Test
    void heartbeatsWithinIntervalWriteRedisOnce() {
        when(redisUtils.getUserInfo("t1")).thenReturn("{\"userId\":\"U1\"}");
        EmbeddedChannel channel = new EmbeddedChannel(handler);
        when(channelContextUtils.getUserId(channel)).thenReturn("U1");

        channel.pipeline().fireUserEventTriggered(handshake("/ws", "t1"));
        channel.writeInbound(new TextWebSocketFrame("heartbeat"));
        channel.readOutbound();
        channel.writeInbound(new TextWebSocketFrame("heartbeat"));
        channel.readOutbound();

        verify(channelContextUtils, times(1)).refreshHeartbeat(channel, "U1");
        verify(channelContextUtils, times(2)).markChannelActive(channel);
        channel.finishAndReleaseAll();
    }
}
