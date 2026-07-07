package code.dream.zchat.config;

import code.dream.zchat.interceptor.ApiMetricsInterceptor;
import code.dream.zchat.interceptor.AuthInterceptor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * spring mvc配置类
 */
@Slf4j
@Configuration
@RequiredArgsConstructor
public class WebMvcConfiguration implements WebMvcConfigurer {
    private final AuthInterceptor authInterceptor;
    private final ApiMetricsInterceptor apiMetricsInterceptor;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        log.info("正在添加自定义拦截器...");
        // 添加api指标收集拦截器
        registry.addInterceptor(apiMetricsInterceptor)
                .addPathPatterns("/**")  // 默认拦截所有请求
                // 排除接口文档地址
                .excludePathPatterns(
                        "/error",
                        "/favicon.ico",
                        "/v2/**",
                        "/v3/**",
                        "/swagger-resources/**",
                        "/swagger-ui.html",
                        "/webjars/**",
                        "/doc.html"
                );
        // 添加鉴权拦截器
        registry.addInterceptor(authInterceptor)
                .addPathPatterns("/**")  // 默认拦截所有请求
                // 排除接口文档地址
                .excludePathPatterns(
                        "/error",
                        "/favicon.ico",
                        "/v2/**",
                        "/v3/**",
                        "/swagger-resources/**",
                        "/swagger-ui.html",
                        "/webjars/**",
                        "/doc.html"
                );
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        // 配置跨域
        registry.addMapping("/**")
                .allowedOrigins("*")
                .allowedMethods("GET", "POST", "PUT", "DELETE", "PATCH")
                .maxAge(3600);
    }
}
