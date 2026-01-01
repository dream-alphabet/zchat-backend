package code.dream.zchat;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@Slf4j
@SpringBootApplication
public class ZChatApplication {
    public static void main(String[] args) {
        SpringApplication.run(ZChatApplication.class, args);
        log.info("服务器启动成功...");
    }
}
