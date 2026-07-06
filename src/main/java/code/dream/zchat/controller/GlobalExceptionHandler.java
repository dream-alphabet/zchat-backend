package code.dream.zchat.controller;

import code.dream.zchat.collector.ApiMetricsCollector;
import code.dream.zchat.entity.enums.ResponseCodeEnum;
import code.dream.zchat.entity.res.common.Result;
import code.dream.zchat.exception.AppException;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.validation.BindException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.NoHandlerFoundException;

@Slf4j
@RestControllerAdvice
@RequiredArgsConstructor
public class GlobalExceptionHandler {
    private final ApiMetricsCollector apiMetricsCollector;

    @ExceptionHandler(value = Exception.class)
    public Result<String> handleException(Exception e, HttpServletRequest request) {
        String url = request.getRequestURI();
        String method = request.getMethod();
        log.error("请求错误，请求地址:{}, 请求方式:{}, 错误信息:", url, method, e);
        if (e instanceof NoHandlerFoundException) {
            // 404不存在
            apiMetricsCollector.recordError(url, method, ResponseCodeEnum.NOT_FOUND);
            return Result.error(ResponseCodeEnum.NOT_FOUND);
        } else if (e instanceof BindException || e instanceof MethodArgumentTypeMismatchException) {
            // 请求参数错误
            apiMetricsCollector.recordError(url, method, ResponseCodeEnum.PARAMETER_ERROR);
            return Result.error(ResponseCodeEnum.PARAMETER_ERROR);
        } else if (e instanceof AppException) {
            // 业务异常
            apiMetricsCollector.recordError(url, method, ResponseCodeEnum.BUSINESS_ERROR);
            Result<String> result = Result.error(ResponseCodeEnum.BUSINESS_ERROR);
            result.setMsg(e.getMessage());
            return result;
        }
        // 服务器内部错误
        apiMetricsCollector.recordError(url, method, ResponseCodeEnum.INTERNAL_ERROR);
        return Result.error(ResponseCodeEnum.INTERNAL_ERROR);
    }
}
