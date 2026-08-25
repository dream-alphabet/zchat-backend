package code.dream.zchat.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 机器人ai配置
 */
@Data
@Component
@ConfigurationProperties(prefix = "spring.ai.robot")
public class AiRobotProperties {
    // 每分钟最多消息数
    private int rateLimit = 10;
}
