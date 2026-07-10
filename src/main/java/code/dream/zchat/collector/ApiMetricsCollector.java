package code.dream.zchat.collector;

import code.dream.zchat.entity.enums.ResponseCodeEnum;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;

/**
 * api请求指标收集器
 */
@Component
@RequiredArgsConstructor
public class ApiMetricsCollector {
    private final MeterRegistry meterRegistry;

    // 缓存已创建的指标，避免重复创建
    private final ConcurrentHashMap<String, Counter> apiCounterMap = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Counter> apiErrorCounterMap = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Timer> apiTimerMap = new ConcurrentHashMap<>();

    /**
     * 记录请求次数
     */
    public void recordRequest(String url, String method, int status) {
        String key = String.format("%s_%s_%s", url, method, status);
        Counter counter = apiCounterMap.computeIfAbsent(key, k ->
                Counter
                        .builder("api_request_total")
                        .description("api接口请求次数")
                        .tag("url", url)
                        .tag("method", method)
                        .tag("status", String.valueOf(status))
                        .register(meterRegistry)
        );
        counter.increment();
    }

    /**
     * 记录请求异常次数
     */
    public void recordError(String url, String method, ResponseCodeEnum codeEnum) {
        String key = String.format("%s_%s_%s", url, method, codeEnum.getCode());
        Counter counter = apiErrorCounterMap.computeIfAbsent(key, k ->
                Counter
                        .builder("api_error_total")
                        .description("api接口错误次数")
                        .tag("url", url)
                        .tag("method", method)
                        .tag("code", String.valueOf(codeEnum.getCode()))
                        .tag("error", codeEnum.getMessage())
                        .register(meterRegistry)
        );
        counter.increment();
    }

    /**
     * 记录响应时间
     */
    public void recordResponseTime(String url, String method, int status, Duration duration) {
        String key = String.format("%s_%s_%s", url, method, status);
        Timer timer = apiTimerMap.computeIfAbsent(key, k ->
                Timer
                        .builder("api_response_duration")
                        .description("api接口响应时间")
                        .publishPercentileHistogram()  // 启用直方图桶
                        .publishPercentiles(0.5, 0.95, 0.99)  // 客户端计算的百分位
                        .tag("url", url)
                        .tag("method", method)
                        .tag("status", String.valueOf(status))
                        .register(meterRegistry)
        );
        timer.record(duration);
    }
}
