package code.dream.zchat.websocket.handler;

import code.dream.zchat.websocket.utils.ChannelContextUtils;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.handler.timeout.IdleState;
import io.netty.handler.timeout.IdleStateEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 心跳超时处理器
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ChannelHandler.Sharable
public class HeartBeatHandler extends ChannelDuplexHandler {
    private final ChannelContextUtils channelContextUtils;

    @Override
    public void userEventTriggered(ChannelHandlerContext ctx, Object event) {
        if (event instanceof IdleStateEvent stateEvent && stateEvent.state() == IdleState.READER_IDLE) {
            log.info("用户id: {} 心跳超时", channelContextUtils.getUserId(ctx.channel()));
            // 心跳超时，关闭连接
            ctx.channel().close();
        }
    }
}
