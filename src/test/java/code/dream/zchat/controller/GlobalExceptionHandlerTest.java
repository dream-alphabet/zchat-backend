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
}
