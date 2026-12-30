package code.dream.zchat.interceptor;

import code.dream.zchat.entity.po.User;
import code.dream.zchat.utils.RedisUtils;
import code.dream.zchat.utils.UserContextUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.method.HandlerMethod;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuthInterceptorTest {

    @Mock
    RedisUtils redisUtils;

    @AfterEach
    void tearDown() {
        UserContextUtils.removeUser();
    }

    private HandlerMethod handlerMethod() throws Exception {
        return new HandlerMethod(new Object(), Object.class.getMethod("toString"));
    }

    // token 续期时 Redis 异常不能把用户残留到线程池线程的 ThreadLocal 里
    @Test
    void refreshFailureDoesNotLeaveUserInThreadLocal() throws Exception {
        AuthInterceptor interceptor = new AuthInterceptor(redisUtils);
        when(redisUtils.getUserInfo("t1")).thenReturn("{\"userId\":\"U1\"}");
        doThrow(new RuntimeException("redis down")).when(redisUtils).refreshTokenIfNeeded(any(), anyString());

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("token", "t1");

        assertThatThrownBy(() -> interceptor.preHandle(request, new MockHttpServletResponse(), handlerMethod()))
                .isInstanceOf(RuntimeException.class);
        assertThat(UserContextUtils.getUser()).isNull();
    }

    // 正常请求写入用户上下文，请求结束必须清理
    @Test
    void successSetsUserAndAfterCompletionClears() throws Exception {
        AuthInterceptor interceptor = new AuthInterceptor(redisUtils);
        when(redisUtils.getUserInfo("t1")).thenReturn("{\"userId\":\"U1\"}");
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("token", "t1");
        HandlerMethod handler = handlerMethod();

        interceptor.preHandle(request, new MockHttpServletResponse(), handler);
        User user = UserContextUtils.getUser();
        assertThat(user).isNotNull();
        assertThat(user.getUserId()).isEqualTo("U1");
        interceptor.afterCompletion(request, new MockHttpServletResponse(), handler, null);
        assertThat(UserContextUtils.getUser()).isNull();
    }
}
