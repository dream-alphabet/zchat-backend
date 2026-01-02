package code.dream.zchat;

import code.dream.zchat.websocket.NettyWebsocket;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.SQLException;

/**
 * 服务初始化
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class InitRun implements ApplicationRunner {
    private final DataSource dataSource;
    private final NettyWebsocket nettyWebsocket;

    @Override
    public void run(ApplicationArguments args) {
        try {
            dataSource.getConnection();
            new Thread(nettyWebsocket).start();
            log.info("服务器启动成功...");
        } catch (SQLException e) {
            log.error("数据库配置错误，请检查数据库配置");
        } catch (Exception e) {
            log.error("服务启动失败", e);
        }
    }
}
