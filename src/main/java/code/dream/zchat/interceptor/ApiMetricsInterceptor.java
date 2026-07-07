package code.dream.zchat.interceptor;

import code.dream.zchat.collector.ApiMetricsCollector;
import code.dream.zchat.entity.enums.ResponseCodeEnum;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;

import java.time.Duration;
import java.time.Instant;

import static code.dream.zchat.constants.Constants.REQUEST_ERROR_CODE_KEY;
import static code.dream.zchat.constants.Constants.REQUEST_START_TIME_KEY;

/**
 * api指标收集拦截器
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ApiMetricsInterceptor implements HandlerInterceptor {
    private final ApiMetricsCollector apiMetricsCollector;

    @Override
    public boolean preHandle(HttpServletRequest request, @NonNull HttpServletResponse response, @NonNull Object handler) {
        // 只记录开始时间，不进行任何拦截
        request.setAttribute(REQUEST_START_TIME_KEY, Instant.now());
        // 永远返回true, 保证afterCompletion执行
        return true;
    }

    @Override
    public void afterCompletion(@NonNull HttpServletRequest request, @NonNull HttpServletResponse response, @NonNull Object handler, Exception ex) {
        // 只处理动态方法请求
        if (!(handler instanceof HandlerMethod)) {
            return;
        }
        // 获取HandlerMethod对应的mapping路径
        String url = (String) request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        String method = request.getMethod();
        int status = response.getStatus();
        // 如果有异常
        Object errorCode = request.getAttribute(REQUEST_ERROR_CODE_KEY);
        if (errorCode instanceof ResponseCodeEnum responseCodeEnum) {
            // 记录请求异常
            apiMetricsCollector.recordError(url, method, responseCodeEnum);
        }
        // 记录请求次数
        apiMetricsCollector.recordRequest(url, method, status);
        // 记录响应时间
        Instant startTime = (Instant) request.getAttribute(REQUEST_START_TIME_KEY);
        if (startTime != null) {
            Duration responseTime = Duration.between(startTime, Instant.now());
            apiMetricsCollector.recordResponseTime(url, method, status, responseTime);
        }
    }
}
