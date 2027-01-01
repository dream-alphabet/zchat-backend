package code.dream.zchat.websocket;

import code.dream.zchat.config.AppConfigProperties;
import code.dream.zchat.websocket.handler.HeartBeatHandler;
import code.dream.zchat.websocket.handler.WebsocketHandler;
import io.netty.bootstrap.ServerBootstrap;
import io.netty.channel.Channel;
import io.netty.channel.ChannelFuture;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.ChannelPipeline;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import io.netty.handler.codec.http.HttpObjectAggregator;
import io.netty.handler.codec.http.HttpServerCodec;
import io.netty.handler.codec.http.websocketx.WebSocketServerProtocolHandler;
import io.netty.handler.logging.LogLevel;
import io.netty.handler.logging.LoggingHandler;
import io.netty.handler.timeout.IdleStateHandler;
import io.netty.util.concurrent.DefaultEventExecutorGroup;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

@Slf4j
@Component
@RequiredArgsConstructor
public class NettyWebsocket {
    private static final EventLoopGroup bossGroup = new NioEventLoopGroup(1);
    private static final EventLoopGroup workerGroup = new NioEventLoopGroup();
    // Redis 鉴权和心跳写入离开 IO 线程，同一连接的回调仍按顺序执行
    private static final DefaultEventExecutorGroup WS_HANDLER_GROUP =
            new DefaultEventExecutorGroup(Math.max(2, Runtime.getRuntime().availableProcessors() * 2));
    private Channel serverChannel;

    private final AppConfigProperties appConfigProperties;
    private final HeartBeatHandler heartBeatHandler;
    private final WebsocketHandler websocketHandler;

    /**
     * 资源关闭——在容器销毁时关闭
     */
    @PreDestroy
    public void close() {
        if (serverChannel != null) {
            serverChannel.close();
        }
        bossGroup.shutdownGracefully();
        workerGroup.shutdownGracefully();
        WS_HANDLER_GROUP.shutdownGracefully();
    }

    public void start() throws InterruptedException {
        ServerBootstrap bootstrap = new ServerBootstrap();
        bootstrap.group(bossGroup, workerGroup);
        bootstrap.channel(NioServerSocketChannel.class);
        bootstrap.handler(new LoggingHandler(LogLevel.DEBUG)).childHandler(new ChannelInitializer<SocketChannel>() {
            @Override
            protected void initChannel(SocketChannel socketChannel) {
                ChannelPipeline pipeline = socketChannel.pipeline();
                // 对http协议的支持
                pipeline.addLast(new HttpServerCodec());
                // 对http消息的支持
                pipeline.addLast(new HttpObjectAggregator(64 * 1024));
                // 心跳 long readerIdleTime, long writerIdleTime, long allIdleTime, TimeUnit unit
                // readerIdleTime 读超时时间，即服务器在多少时间内没有收到客户端的请求，就会触发读超时事件
                // writerIdleTime 写超时时间，即服务器在多少时间内没有向客户端发送响应，就会触发写超时事件
                // allIdleTime 所有超时时间，即服务器在多少时间内没有收到客户端的请求或向客户端发送响应，就会触发所有超时事件
                // 15秒内没有收到客户端的请求就触发读超时；客户端 5 秒一次心跳，留足弱网抖动余量
                pipeline.addLast(new IdleStateHandler(15, 0, 0, TimeUnit.SECONDS));
                // 心跳超时处理器
                pipeline.addLast(heartBeatHandler);
                // 对websocket协议的支持
                pipeline.addLast(new WebSocketServerProtocolHandler("/ws", null, true, 64 * 1024, true, true));
                // websocket处理器
                pipeline.addLast(WS_HANDLER_GROUP, websocketHandler);
            }
        });
        ChannelFuture channelFuture = bootstrap.bind(appConfigProperties.getWsPort()).sync();
        serverChannel = channelFuture.channel();
        log.info("websocket服务启动成功，端口：{}", appConfigProperties.getWsPort());
    }
}
