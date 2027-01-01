package code.dream.zchat.interceptor;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 接口固定窗口限流。key 为 rate:{action}:{principal}。
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface RateLimit {
    String action();

    int limit();

    long windowSeconds() default 60;

    Principal principal() default Principal.USER;

    String message() default "操作过于频繁，请稍后再试";

    enum Principal {
        USER,
        CLIENT_IP
    }
}
