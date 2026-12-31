package code.dream.zchat.controller;

import code.dream.zchat.entity.enums.ResponseCodeEnum;
import code.dream.zchat.entity.res.common.Result;
import code.dream.zchat.exception.AppException;
import code.dream.zchat.exception.UnauthorizedException;
import jakarta.servlet.http.HttpServletRequest;
import java.sql.SQLException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.BindException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.NoHandlerFoundException;

import static code.dream.zchat.constants.Constants.REQUEST_ERROR_CODE_KEY;

@Slf4j
@RestControllerAdvice
@RequiredArgsConstructor
public class GlobalExceptionHandler {
    @ExceptionHandler(value = Exception.class)
    public ResponseEntity<Result<String>> handleException(Exception e, HttpServletRequest request) {
        String url = (String) request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        String method = request.getMethod();
        if (e instanceof NoHandlerFoundException
                || e instanceof org.springframework.web.servlet.resource.NoResourceFoundException) {
            // 404不存在
            log.warn("接口不存在，请求地址:{}, 请求方式:{}", url, method);
            request.setAttribute(REQUEST_ERROR_CODE_KEY, ResponseCodeEnum.NOT_FOUND);
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Result.error(ResponseCodeEnum.NOT_FOUND));
        } else if (e instanceof org.springframework.web.HttpRequestMethodNotSupportedException) {
            // 请求方式不支持（如已改为 POST 的接口被 GET 调用）
            log.warn("请求方式不支持，请求地址:{}, 请求方式:{}", url, method);
            request.setAttribute(REQUEST_ERROR_CODE_KEY, ResponseCodeEnum.METHOD_NOT_ALLOWED);
            return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED).body(Result.error(ResponseCodeEnum.METHOD_NOT_ALLOWED));
        } else if (e instanceof BindException || e instanceof MethodArgumentTypeMismatchException
                || e instanceof MissingServletRequestParameterException
                || e instanceof jakarta.validation.ConstraintViolationException
                || e instanceof org.springframework.http.converter.HttpMessageNotReadableException
                || e instanceof org.springframework.web.multipart.support.MissingServletRequestPartException
                || e instanceof org.springframework.web.multipart.MaxUploadSizeExceededException) {
            // 请求参数错误：优先返回具体的校验提示，拿不到再回退通用文案
            String errorMsg = null;
            if (e instanceof BindException bindException
                    && bindException.getBindingResult().getFieldError() != null) {
                errorMsg = bindException.getBindingResult().getFieldError().getDefaultMessage();
            } else if (e instanceof jakarta.validation.ConstraintViolationException violationException
                    && !violationException.getConstraintViolations().isEmpty()) {
                errorMsg = violationException.getConstraintViolations().iterator().next().getMessage();
            }
            log.warn("请求参数错误，请求地址:{}, 请求方式:{}, 错误: {}", url, method, e.getMessage());
            request.setAttribute(REQUEST_ERROR_CODE_KEY, ResponseCodeEnum.PARAMETER_ERROR);
            Result<String> result = Result.error(ResponseCodeEnum.PARAMETER_ERROR);
            if (errorMsg != null && !errorMsg.isBlank()) {
                result.setMsg(errorMsg);
            }
            return ResponseEntity.badRequest().body(result);
        } else if (e instanceof AppException) {
            // 业务异常
            log.warn("业务异常，请求地址:{}, 请求方式:{}, 信息: {}", url, method, e.getMessage());
            request.setAttribute(REQUEST_ERROR_CODE_KEY, ResponseCodeEnum.BUSINESS_ERROR);
            Result<String> result = Result.error(ResponseCodeEnum.BUSINESS_ERROR);
            result.setMsg(e.getMessage());
            return ResponseEntity.badRequest().body(result);
        } else if (e instanceof UnauthorizedException) {
            // 未登录
            log.warn("未登录访问，请求地址:{}, 请求方式:{}", url, method);
            request.setAttribute(REQUEST_ERROR_CODE_KEY, ResponseCodeEnum.UNAUTHORIZED);
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Result.error(ResponseCodeEnum.UNAUTHORIZED));
        } else if (e instanceof org.springframework.dao.DataIntegrityViolationException dataError) {
            // 只有数据本身不合法（超长/唯一键冲突）才是 400；连接断开、死锁等后端故障仍是 500。
            // 优先按 MySQL 错误码判断，不依赖具体文案
            String cause = String.valueOf(dataError.getMostSpecificCause().getMessage());
            SQLException sqlException = findSqlException(dataError);
            boolean inputInvalid = sqlException != null && isInputInvalidSqlError(sqlException.getErrorCode());
            if (!inputInvalid && (sqlException == null || sqlException.getErrorCode() == 0)) {
                inputInvalid = cause.contains("Data too long")
                        || cause.contains("Incorrect string value")
                        || cause.contains("Duplicate entry")
                        || cause.contains("doesn't have a default value")
                        || cause.contains("Out of range value");
            }
            if (inputInvalid) {
                log.warn("请求数据不合法，请求地址:{}, 请求方式:{}, 错误: {}", url, method, cause);
                request.setAttribute(REQUEST_ERROR_CODE_KEY, ResponseCodeEnum.PARAMETER_ERROR);
                return ResponseEntity.badRequest().body(Result.error(ResponseCodeEnum.PARAMETER_ERROR));
            }
            log.error("数据库写入失败，请求地址:{}, 请求方式:{}, 错误信息:", url, method, e);
            request.setAttribute(REQUEST_ERROR_CODE_KEY, ResponseCodeEnum.INTERNAL_ERROR);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(Result.error(ResponseCodeEnum.INTERNAL_ERROR));
        }
        // 服务器内部错误
        log.error("请求错误，请求地址:{}, 请求方式:{}, 错误信息:", url, method, e);
        request.setAttribute(REQUEST_ERROR_CODE_KEY, ResponseCodeEnum.INTERNAL_ERROR);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(Result.error(ResponseCodeEnum.INTERNAL_ERROR));
    }

    // 异常链里可能有包装用的零错误码 SQLException；优先取最里层带非 0 错误码的，兜底最里层
    private static SQLException findSqlException(Throwable throwable) {
        SQLException deepest = null;
        SQLException nonZero = null;
        Throwable current = throwable;
        while (current != null) {
            if (current instanceof SQLException sqlException) {
                deepest = sqlException;
                if (sqlException.getErrorCode() != 0) {
                    nonZero = sqlException;
                }
            }
            current = current.getCause();
        }
        return nonZero != null ? nonZero : deepest;
    }

    // MySQL 常见“请求数据不合法”错误码：1406 超长、1062 唯一键冲突、1048 非空、1264 越界、1366 错误字符
    private static boolean isInputInvalidSqlError(int errorCode) {
        return errorCode == 1406 || errorCode == 1062 || errorCode == 1048
                || errorCode == 1264 || errorCode == 1366;
    }
}
