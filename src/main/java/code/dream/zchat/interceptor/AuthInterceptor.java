package code.dream.zchat.interceptor;

import cn.hutool.json.JSONUtil;
import code.dream.zchat.collector.ApiMetricsCollector;
import code.dream.zchat.entity.enums.ResponseCodeEnum;
import code.dream.zchat.entity.po.User;
import code.dream.zchat.utils.RedisUtils;
import code.dream.zchat.utils.StringTools;
import code.dream.zchat.utils.UserContextUtils;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.lang.NonNull;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import java.time.Duration;
import java.time.Instant;

import static code.dream.zchat.constants.Constants.REQUEST_START_TIME_KEY;
import static code.dream.zchat.constants.Constants.TOKEN_HEADER;

/**
 * 鉴权拦截器
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AuthInterceptor implements HandlerInterceptor {
    private final RedisUtils redisUtils;
    private final ApiMetricsCollector apiMetricsCollector;

    @Override
    public boolean preHandle(@NonNull HttpServletRequest request, @NonNull HttpServletResponse response, @NonNull Object handler) {
        // 如果不是动态方法
        if (!(handler instanceof HandlerMethod handlerMethod)) {
            // 直接放行
            return true;
        }
        // 记录请求开始时间，用于统计请求响应时间
        request.setAttribute(REQUEST_START_TIME_KEY, Instant.now());
        // 从请求头中获取token
        String token = request.getHeader(TOKEN_HEADER);
        log.info("登录校验, token: {}", token);
        boolean allowPass = canAllowPass(handlerMethod);
        // 请求地址和请求方式
        String url = request.getRequestURI();
        String method = request.getMethod();
        // token为空根据是否有AllowPass注解返回
        if (StringTools.isEmpty(token)) {
            if (!allowPass) {
                apiMetricsCollector.recordError(url, method, ResponseCodeEnum.UNAUTHORIZED);
                response.setStatus(401);
            }
            return allowPass;
        }
        String userInfo = redisUtils.getUserInfo(token);
        if (StringTools.isEmpty(userInfo)) {
            if (!allowPass) {
                apiMetricsCollector.recordError(url, method, ResponseCodeEnum.UNAUTHORIZED);
                response.setStatus(401);
            }
            return allowPass;
        }
        try {
            // 解析userInfo
            User user = JSONUtil.toBean(userInfo, User.class);
            UserContextUtils.setUser(user);
            return true;
        } catch (Exception e) {
            // 解析登录用户信息失败
            log.error("解析登录用户信息失败, userInfo: {}", userInfo);
            if (!allowPass) {
                apiMetricsCollector.recordError(url, method, ResponseCodeEnum.UNAUTHORIZED);
                response.setStatus(401);
            }
            return allowPass;
        }
    }

    @Override
    public void afterCompletion(@NonNull HttpServletRequest request, @NonNull HttpServletResponse response, @NonNull Object handler, Exception ex) {
        // 如果不是动态方法
        if (!(handler instanceof HandlerMethod)) {
            return;
        }
        // 记录请求次数
        apiMetricsCollector.recordRequest(request.getRequestURI(), request.getMethod(), response.getStatus());
        // 获取请求开始时间
        Instant startTime = (Instant) request.getAttribute(REQUEST_START_TIME_KEY);
        Duration responseTime = Duration.between(startTime, Instant.now());
        // 记录响应时间
        apiMetricsCollector.recordResponseTime(request.getRequestURI(), request.getMethod(), response.getStatus(), responseTime);
        // 请求完成之后删除用户信息
        UserContextUtils.removeUser();
    }

    // 判断是否可以放行
    private boolean canAllowPass(HandlerMethod handlerMethod) {
        // 获取方法上的注解
        AllowPass methodAllowPass = handlerMethod.getMethodAnnotation(AllowPass.class);
        // 如果方法上有@AllowPass注解
        if (methodAllowPass != null) {
            return methodAllowPass.value();
        }
        // 获取类上的注解
        AllowPass classAllowPass = handlerMethod.getBeanType().getAnnotation(AllowPass.class);
        // 类上有@AllowPass注解且值为true，则放行
        return classAllowPass != null && classAllowPass.value();
    }
}
