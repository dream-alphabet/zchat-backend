package code.dream.zchat.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 应用相关设置
 */
@Data
@Component
@ConfigurationProperties(prefix = "app")
public class AppConfigProperties {
    // web服务端口
    private Integer webPort;
    // websocket服务端口
    private Integer wsPort;
    // 文件存储目录
    private String fileFolder;
}
