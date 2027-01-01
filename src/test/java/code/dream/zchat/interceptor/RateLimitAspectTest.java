package code.dream.zchat.interceptor;

import code.dream.zchat.entity.po.User;
import code.dream.zchat.exception.AppException;
import code.dream.zchat.utils.ClientIpResolver;
import code.dream.zchat.utils.RedisUtils;
import code.dream.zchat.utils.UserContextUtils;
import org.aspectj.lang.ProceedingJoinPoint;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RateLimitAspectTest {

    @Mock
    RedisUtils redisUtils;
    @Mock
    ClientIpResolver clientIpResolver;
    @Mock
    ProceedingJoinPoint joinPoint;

    RateLimitAspect aspect;

    static class Sample {
        @RateLimit(action = "test:user", limit = 3)
        void userAction() {
        }

        @RateLimit(action = "test:ip", limit = 5, windowSeconds = 30,
                principal = RateLimit.Principal.CLIENT_IP, message = "请求太频繁")
        void ipAction() {
        }
    }

    @BeforeEach
    void setUp() {
        aspect = new RateLimitAspect(redisUtils, clientIpResolver);
    }

    @AfterEach
    void tearDown() {
        UserContextUtils.removeUser();
        RequestContextHolder.resetRequestAttributes();
    }

    private RateLimit annotation(String method) throws Exception {
        return Sample.class.getDeclaredMethod(method).getAnnotation(RateLimit.class);
    }

    @Test
    void userLimitAllowsWithinLimit() throws Throwable {
        User user = new User();
        user.setUserId("U1");
        UserContextUtils.setUser(user);
        when(redisUtils.tryInc("rate:test:user:U1", 3, 60)).thenReturn(true);
        when(joinPoint.proceed()).thenReturn("ok");

        Object result = aspect.limit(joinPoint, annotation("userAction"));

        assertThat(result).isEqualTo("ok");
        verify(joinPoint).proceed();
    }

    @Test
    void userLimitRejectsWhenExceeded() throws Throwable {
        User user = new User();
        user.setUserId("U1");
        UserContextUtils.setUser(user);
        when(redisUtils.tryInc("rate:test:user:U1", 3, 60)).thenReturn(false);

        assertThatThrownBy(() -> aspect.limit(joinPoint, annotation("userAction")))
                .isInstanceOf(AppException.class)
                .hasMessage("操作过于频繁，请稍后再试");
        verify(joinPoint, never()).proceed();
    }

    @Test
    void ipLimitUsesClientIpAndCustomWindow() throws Throwable {
        MockHttpServletRequest request = new MockHttpServletRequest();
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        when(clientIpResolver.resolve(request)).thenReturn("1.2.3.4");
        when(redisUtils.tryInc("rate:test:ip:1.2.3.4", 5, 30)).thenReturn(true);
        when(joinPoint.proceed()).thenReturn("ok");

        Object result = aspect.limit(joinPoint, annotation("ipAction"));

        assertThat(result).isEqualTo("ok");
        verify(clientIpResolver).resolve(request);
        verify(joinPoint).proceed();
    }

    @Test
    void ipLimitUsesAnnotationMessage() throws Throwable {
        MockHttpServletRequest request = new MockHttpServletRequest();
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        when(clientIpResolver.resolve(request)).thenReturn("1.2.3.4");
        when(redisUtils.tryInc("rate:test:ip:1.2.3.4", 5, 30)).thenReturn(false);

        assertThatThrownBy(() -> aspect.limit(joinPoint, annotation("ipAction")))
                .isInstanceOf(AppException.class)
                .hasMessage("请求太频繁");
        verify(joinPoint, never()).proceed();
    }

    @Test
    void springProxyAppliesAnnotation() {
        User user = new User();
        user.setUserId("U1");
        UserContextUtils.setUser(user);
        when(redisUtils.tryInc("rate:test:user:U1", 3, 60)).thenReturn(true);
        AspectJProxyFactory factory = new AspectJProxyFactory(new Sample());
        factory.addAspect(aspect);
        Sample proxy = factory.getProxy();

        proxy.userAction();

        verify(redisUtils).tryInc("rate:test:user:U1", 3, 60);
    }
}
