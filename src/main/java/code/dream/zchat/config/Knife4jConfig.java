package code.dream.zchat.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * swagger接口文档配置
 */
@Configuration
public class Knife4jConfig {
    @Bean
    public OpenAPI openAPI(){
        return new OpenAPI()
                // 接口文档标题
                .info(new Info()
                        // 接口文档标题
                        .title("ZChat API接口文档")
                        // 接口文档简介
                        .description("ZChat API接口文档")
                        // 接口文档版本
                        .version("v1.0.0")
                        // 开发者联系方式
                        .contact(new Contact().name("dream").email("2985984726@qq.com")));
    }
}
