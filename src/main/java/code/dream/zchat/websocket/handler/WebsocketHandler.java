package code.dream.zchat.websocket.handler;

import cn.hutool.json.JSONUtil;
import code.dream.zchat.entity.dto.SendMessageDto;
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

    // 连接成功时(客户端连接时)调用
    @Override
    public void channelActive(ChannelHandlerContext ctx) {
        log.info("连接成功: {}", ctx.channel().id());
    }

    // 连接关闭时(客户端关闭连接时)调用
    @Override
    public void channelInactive(ChannelHandlerContext ctx) {
        log.info("连接关闭: {}", ctx.channel().id());
        channelContextUtils.removeChannel(ctx.channel());
    }

    @Override
    protected void channelRead0(ChannelHandlerContext ctx, TextWebSocketFrame textWebSocketFrame) {
        String userId = channelContextUtils.getUserId(ctx.channel());
        String message = textWebSocketFrame.text();
        log.info("接收用户id为{}的消息: {}", userId, message);
        // TODO 保存心跳，只要用户发送消息
        // redisComponent.setUserHeartbeat(userId);
        SendMessageDto sendMessageDto = JSONUtil.toBean(message, SendMessageDto.class);
        channelContextUtils.sendMessage(sendMessageDto);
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
            // TODO 检查token是否有效
            channelContextUtils.addChannel(ctx.channel(), token);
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
