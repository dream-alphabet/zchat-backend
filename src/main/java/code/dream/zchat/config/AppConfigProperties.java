package code.dream.zchat.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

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
    // TURN REST 临时凭证签名密钥
    private String turnSecret;
    // 可信反向代理地址列表（仅信任这些来源的 X-Real-IP / X-Forwarded-For）
    private List<String> trustedProxies = new ArrayList<>();
}
