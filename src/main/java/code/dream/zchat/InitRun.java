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
            // 校验数据库连接是否正常
            dataSource.getConnection();
            // 启动websocket服务
            new Thread(nettyWebsocket).start();
            log.info("web服务启动成功，端口: {}", appConfigProperties.getWebPort());
        } catch (SQLException e) {
            log.error("数据库配置错误，请检查数据库配置");
        } catch (Exception e) {
            log.error("服务启动失败", e);
        }
    }
}
