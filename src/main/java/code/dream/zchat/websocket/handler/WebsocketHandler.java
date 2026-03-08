package code.dream.zchat.websocket.handler;

import cn.hutool.json.JSONUtil;
import code.dream.zchat.entity.po.User;
import code.dream.zchat.utils.RedisUtils;
import code.dream.zchat.utils.StringTools;
import code.dream.zchat.websocket.utils.ChannelContextUtils;
import io.netty.channel.ChannelHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.handler.codec.http.websocketx.TextWebSocketFrame;
import io.netty.handler.codec.http.websocketx.WebSocketServerProtocolHandler;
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
        String message = textWebSocketFrame.text();
        log.info("接收用户id为{}的消息: {}", userId, message);
        // 保存心跳，只要用户发送消息
        redisUtils.saveHeartbeat(userId);
    }

    @Override
    public void userEventTriggered(ChannelHandlerContext ctx, Object event) {
        // 握手完成事件
        if (event instanceof WebSocketServerProtocolHandler.HandshakeComplete complete) {
            // 获取握手请求的uri
            String requestUri = complete.requestUri();
            String token = getToken(requestUri);
            // 检查token是否为空
            if (!StringUtils.hasText(token)) {
                log.info("获取token失败，关闭连接");
                ctx.channel().close();
                return;
            }
            // 检查token是否有效
            String userInfo = redisUtils.getUserInfo(token);
            if (StringTools.isEmpty(userInfo)) {
                log.info("获取用户信息失败，关闭连接");
                ctx.channel().close();
                return;
            }
            // 解析userInfo
            User user = JSONUtil.toBean(userInfo, User.class);
            channelContextUtils.addChannel(ctx.channel(), user.getUserId());
        }
    }

    // 从uri中提取token
    private String getToken(String uri) {
        // 检查uri是否为空或不包含查询参数
        if (!StringUtils.hasText(uri) || !uri.contains("?")) {
            return null;
        }
        // 检查查询参数是否符合预期格式
        String[] queryParams = uri.split("\\?");
        if (queryParams.length != 2) {
            return null;
        }
        String[] params = queryParams[1].split("=");
        if (params.length != 2) {
            return null;
        }
        return params[1];
    }
}
