package code.dream.zchat.websocket.handler;

import cn.hutool.json.JSONUtil;
import code.dream.zchat.entity.po.User;
import code.dream.zchat.utils.RedisUtils;
import code.dream.zchat.utils.StringTools;
import code.dream.zchat.websocket.utils.ChannelContextUtils;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.handler.codec.http.websocketx.CloseWebSocketFrame;
import io.netty.handler.codec.http.websocketx.TextWebSocketFrame;
import io.netty.handler.codec.http.websocketx.WebSocketServerProtocolHandler;
import io.netty.util.AttributeKey;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * websocket处理器
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ChannelHandler.Sharable
public class WebsocketHandler extends SimpleChannelInboundHandler<TextWebSocketFrame> {
    private static final AttributeKey<String> TOKEN = AttributeKey.newInstance("token");
    private static final AttributeKey<Long> TOKEN_CHECK_AT = AttributeKey.newInstance("tokenCheckAt");
    private static final AttributeKey<Long> HEARTBEAT_WRITE_AT = AttributeKey.newInstance("heartbeatWriteAt");
    // 心跳 Redis TTL 15s，最多每 10s 续写一次，减少高频消息/心跳帧写 Redis
    private static final long HEARTBEAT_WRITE_INTERVAL_MS = 10_000L;
    private final ChannelContextUtils channelContextUtils;
    private final RedisUtils redisUtils;

    // 连接成功时(客户端连接时)调用
    @Override
    public void channelActive(ChannelHandlerContext ctx) {
        log.info("连接成功: {}", ctx.channel().id());
    }

    // 连接关闭时(客户端关闭连接时)调用
    @Override
    public void channelInactive(ChannelHandlerContext ctx) {
        log.info("连接关闭, channel id: {}, 用户id: {}", ctx.channel().id(), channelContextUtils.getUserId(ctx.channel()));
        channelContextUtils.removeChannel(ctx.channel());
    }

    @Override
    protected void channelRead0(ChannelHandlerContext ctx, TextWebSocketFrame textWebSocketFrame) {
        String userId = channelContextUtils.getUserId(ctx.channel());
        String token = ctx.channel().attr(TOKEN).get();
        // 握手未完成或 token 已被注销（退出登录），关闭连接
        if (StringUtils.isEmpty(userId) || !StringUtils.hasText(token)) {
            closeUnauthorized(ctx);
            return;
        }
        String message = textWebSocketFrame.text();
        boolean heartbeat = "heartbeat".equals(message);
        // 心跳不打印；token 校验对心跳降为每 30 秒一次，减少 Redis 查询
        long now = System.currentTimeMillis();
        Long lastCheck = ctx.channel().attr(TOKEN_CHECK_AT).get();
        if (!heartbeat || lastCheck == null || now - lastCheck > 30_000L) {
            if (StringTools.isEmpty(redisUtils.getUserInfo(token))) {
                closeUnauthorized(ctx);
                return;
            }
            ctx.channel().attr(TOKEN_CHECK_AT).set(now);
        }
        if (!heartbeat) {
            log.debug("接收用户id为{}的消息: {}", userId, message);
        }
        // 心跳按时间节流写入，TTL 15s 内至少续写一次
        Long lastHeartbeatWrite = ctx.channel().attr(HEARTBEAT_WRITE_AT).get();
        if (lastHeartbeatWrite == null || now - lastHeartbeatWrite >= HEARTBEAT_WRITE_INTERVAL_MS) {
            channelContextUtils.refreshHeartbeat(ctx.channel(), userId);
            ctx.channel().attr(HEARTBEAT_WRITE_AT).set(now);
        }
        channelContextUtils.markChannelActive(ctx.channel());
        // 心跳回执，供客户端检测半开连接
        if (heartbeat) {
            ctx.writeAndFlush(new TextWebSocketFrame("heartbeat"));
        }
    }

    @Override
    public void userEventTriggered(ChannelHandlerContext ctx, Object event) {
        // 握手完成事件
        if (event instanceof WebSocketServerProtocolHandler.HandshakeComplete complete) {
            // 优先读 token 请求头，兼容老客户端仍放在 URL query 里的 token
            String token = complete.requestHeaders().get("token");
            if (!StringUtils.hasText(token)) {
                token = getToken(complete.requestUri());
            }
            // 检查token是否为空
            if (!StringUtils.hasText(token)) {
                log.info("获取token失败，关闭连接");
                closeUnauthorized(ctx);
                return;
            }
            // 检查token是否有效
            String userInfo = redisUtils.getUserInfo(token);
            if (StringTools.isEmpty(userInfo)) {
                log.info("获取用户信息失败，关闭连接");
                closeUnauthorized(ctx);
                return;
            }
            // 解析userInfo
            User user = JSONUtil.toBean(userInfo, User.class);
            ctx.channel().attr(TOKEN).set(token);
            channelContextUtils.bindAuthToken(ctx.channel(), token);
            channelContextUtils.addChannel(ctx.channel(), user.getUserId());
        }
    }

    // 登录态失效时用明确关闭码通知客户端停止重连
    private void closeUnauthorized(ChannelHandlerContext ctx) {
        ctx.channel().writeAndFlush(new CloseWebSocketFrame(4001, "unauthorized"))
                .addListener(ChannelFutureListener.CLOSE);
    }

    // 从uri中提取token
    private String getToken(String uri) {
        if (!StringUtils.hasText(uri)) {
            return null;
        }
        java.util.List<String> tokens = new io.netty.handler.codec.http.QueryStringDecoder(uri).parameters().get("token");
        return tokens == null || tokens.isEmpty() ? null : tokens.get(0);
    }
}
