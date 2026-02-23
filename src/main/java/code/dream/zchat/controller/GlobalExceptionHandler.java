package code.dream.zchat.controller;

import code.dream.zchat.entity.enums.ResponseCodeEnum;
import code.dream.zchat.entity.res.common.Result;
import code.dream.zchat.exception.AppException;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.validation.BindException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.NoHandlerFoundException;

@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {
    @ExceptionHandler(value = Exception.class)
    public Result<String> handleException(Exception e, HttpServletRequest request) {
        log.error("请求错误，请求地址{},错误信息:", request.getRequestURL(), e);
        if (e instanceof NoHandlerFoundException) {
            // 404不存在
            return Result.error(ResponseCodeEnum.NOT_FOUND);
        } else if (e instanceof BindException || e instanceof MethodArgumentTypeMismatchException) {
            // 请求参数错误
            return Result.error(ResponseCodeEnum.PARAMETER_ERROR);
        } else if (e instanceof AppException) {
            // 业务异常
            Result<String> result = Result.error(ResponseCodeEnum.BUSINESS_ERROR);
            result.setMsg(e.getMessage());
            return result;
        }
        // 服务器内部错误
        return Result.error(ResponseCodeEnum.INTERNAL_ERROR);
    }
}
