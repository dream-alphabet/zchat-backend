package code.dream.zchat;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
@MapperScan("code.dream.zchat.mapper")
public class ZChatApplication {
    public static void main(String[] args) {
        SpringApplication.run(ZChatApplication.class, args);
    }
}
