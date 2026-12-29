package code.dream.zchat;

import code.dream.zchat.config.AppConfigProperties;
import code.dream.zchat.websocket.NettyWebsocket;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.SQLException;

/**
 * 服务器初始化运行
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class InitRun implements ApplicationRunner {
    private final DataSource dataSource;
    private final NettyWebsocket nettyWebsocket;
    private final AppConfigProperties appConfigProperties;

    @Override
    public void run(ApplicationArguments args) {
        try {
            // 校验数据库连接是否正常（连接用完立即归还连接池）
            try (java.sql.Connection ignored = dataSource.getConnection()) {
                // 仅做连通性检查
            }
        } catch (SQLException e) {
            log.error("数据库配置错误，请检查数据库配置", e);
            // 启动失败必须让进程退出，交给容器重启，不能带着未初始化的服务继续运行
            throw new IllegalStateException("数据库连接失败", e);
        }
        try {
            // 同步绑定端口，绑定失败直接终止启动；不阻塞主线程
            nettyWebsocket.start();
            log.info("web服务启动成功，端口: {}", appConfigProperties.getWebPort());
        } catch (Exception e) {
            log.error("服务启动失败", e);
            throw new IllegalStateException("websocket服务启动失败", e);
        }
    }
}
