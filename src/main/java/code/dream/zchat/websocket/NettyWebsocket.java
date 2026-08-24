package code.dream.zchat.websocket;

import code.dream.zchat.config.AppConfigProperties;
import code.dream.zchat.websocket.handler.HeartBeatHandler;
import code.dream.zchat.websocket.handler.WebsocketHandler;
import io.netty.bootstrap.ServerBootstrap;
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
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

@Slf4j
@Component
@RequiredArgsConstructor
public class NettyWebsocket implements Runnable {
    private static final EventLoopGroup bossGroup = new NioEventLoopGroup(1);
    private static final EventLoopGroup workerGroup = new NioEventLoopGroup();

    private final AppConfigProperties appConfigProperties;
    private final HeartBeatHandler heartBeatHandler;
    private final WebsocketHandler websocketHandler;

    /**
     * 资源关闭——在容器销毁时关闭
     */
    @PreDestroy
    public void close() {
        bossGroup.shutdownGracefully();
        workerGroup.shutdownGracefully();
    }

    @Override
    public void run() {
        try {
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
                    // 6秒内没有收到客户端的请求，就会触发读超时事件，因为客户端发送心跳包的时间间隔是5秒
                    pipeline.addLast(new IdleStateHandler(6, 0, 0, TimeUnit.SECONDS));
                    // 心跳超时处理器
                    pipeline.addLast(heartBeatHandler);
                    // 对websocket协议的支持
                    pipeline.addLast(new WebSocketServerProtocolHandler("/ws", null, true, 64 * 1024, true, true));
                    // websocket处理器
                    pipeline.addLast(websocketHandler);
                }
            });
            ChannelFuture channelFuture = bootstrap.bind(appConfigProperties.getWsPort()).sync();
            log.info("websocket服务启动成功，端口：{}", appConfigProperties.getWsPort());
            channelFuture.channel().closeFuture().sync();
        } catch (Exception e) {
            log.error("websocket服务启动失败，端口：{}", appConfigProperties.getWsPort(), e);
        } finally {
            bossGroup.shutdownGracefully();
            workerGroup.shutdownGracefully();
        }
    }
}

