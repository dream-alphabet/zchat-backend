package code.dream.zchat.controller;

import code.dream.zchat.entity.res.common.Result;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.BindException;

import static org.assertj.core.api.Assertions.assertThat;

class GlobalExceptionHandlerTest {

    // 参数校验失败要把具体字段提示带回前端，而不是统一“请求参数错误”
    @Test
    void validationErrorReturnsFieldMessage() {
        BeanPropertyBindingResult bindingResult = new BeanPropertyBindingResult(
                new code.dream.zchat.entity.req.moments.PublishMomentsReq(), "req");
        bindingResult.rejectValue("content", "Size", "文字内容不能超过1000字");
        BindException exception = new BindException(bindingResult);
        GlobalExceptionHandler handler = new GlobalExceptionHandler();

        ResponseEntity<Result<String>> response = handler.handleException(exception, new MockHttpServletRequest());

        assertThat(response.getStatusCode().value()).isEqualTo(400);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getMsg()).isEqualTo("文字内容不能超过1000字");
    }

    // 数据库层数据不合法（如超长/唯一键冲突）返回 400，不能当 500 服务端故障
    @Test
    void dataIntegrityViolationReturnsBadRequest() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();

        ResponseEntity<Result<String>> response = handler.handleException(
                new org.springframework.dao.DataIntegrityViolationException("Data too long for column"), new MockHttpServletRequest());

        assertThat(response.getStatusCode().value()).isEqualTo(400);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getCode()).isEqualTo(code.dream.zchat.entity.enums.ResponseCodeEnum.PARAMETER_ERROR.getCode());
    }

    // 数据库连接中断/死锁属于后端故障，仍返回 500，不能伪装成参数错误
    @Test
    void databaseFailureStillReturnsServerError() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();

        ResponseEntity<Result<String>> response = handler.handleException(
                new org.springframework.dao.DataIntegrityViolationException("Communications link failure"), new MockHttpServletRequest());

        assertThat(response.getStatusCode().value()).isEqualTo(500);
    }

    // 带 MySQL 错误码（1406 超长）的异常即使文案是中文也按 400 处理
    @Test
    void sqlErrorCodeClassifiedAsBadRequest() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();
        java.sql.SQLException sql = new java.sql.SQLException("列值超长", "22001", 1406);
        org.springframework.dao.DataIntegrityViolationException ex =
                new org.springframework.dao.DataIntegrityViolationException("Data integrity violation", sql);

        ResponseEntity<Result<String>> response = handler.handleException(ex, new MockHttpServletRequest());

        assertThat(response.getStatusCode().value()).isEqualTo(400);
    }

    // 数据库连接错误码（非输入错误）仍返回 500
    @Test
    void nonInputSqlErrorCodeStillServerError() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();
        java.sql.SQLException sql = new java.sql.SQLException("deadlock", "40001", 1213);
        org.springframework.dao.DataIntegrityViolationException ex =
                new org.springframework.dao.DataIntegrityViolationException("Data integrity violation", sql);

        ResponseEntity<Result<String>> response = handler.handleException(ex, new MockHttpServletRequest());

        assertThat(response.getStatusCode().value()).isEqualTo(500);
    }

    // 驱动未填错误码时按文案兜底，超长仍判 400
    @Test
    void sqlExceptionWithZeroErrorCodeFallsBackToMessage() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();
        java.sql.SQLException sql = new java.sql.SQLException("Data too long for column 'message_content'", "HY000", 0);
        org.springframework.dao.DataIntegrityViolationException ex =
                new org.springframework.dao.DataIntegrityViolationException("Data integrity violation", sql);

        ResponseEntity<Result<String>> response = handler.handleException(ex, new MockHttpServletRequest());

        assertThat(response.getStatusCode().value()).isEqualTo(400);
    }

    // 外层包装 SQLException 错误码为 0 时仍要取里层 MySQL 错误码判断
    @Test
    void wrappedSqlExceptionUsesInnerErrorCode() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();
        java.sql.SQLException inner = new java.sql.SQLException("outer", "23000", 0);
        inner.initCause(new java.sql.SQLException("Data too long", "22001", 1406));
        org.springframework.dao.DataIntegrityViolationException ex =
                new org.springframework.dao.DataIntegrityViolationException("Data integrity violation", inner);

        ResponseEntity<Result<String>> response = handler.handleException(ex, new MockHttpServletRequest());

        assertThat(response.getStatusCode().value()).isEqualTo(400);
    }
}
