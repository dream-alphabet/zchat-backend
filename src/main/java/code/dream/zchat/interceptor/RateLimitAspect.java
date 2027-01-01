package code.dream.zchat.interceptor;

import code.dream.zchat.entity.po.User;
import code.dream.zchat.exception.AppException;
import code.dream.zchat.utils.ClientIpResolver;
import code.dream.zchat.utils.RedisUtils;
import code.dream.zchat.utils.StringTools;
import code.dream.zchat.utils.UserContextUtils;
import lombok.RequiredArgsConstructor;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * 统一处理简单固定窗口限流；聊天发送的多级配额退款逻辑仍由控制器自行处理。
 */
@Aspect
@Component
@RequiredArgsConstructor
public class RateLimitAspect {
    private final RedisUtils redisUtils;
    private final ClientIpResolver clientIpResolver;

    @Around("@annotation(rateLimit)")
    public Object limit(ProceedingJoinPoint joinPoint, RateLimit rateLimit) throws Throwable {
        String principal;
        if (rateLimit.principal() == RateLimit.Principal.CLIENT_IP) {
            ServletRequestAttributes attributes =
                    (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
            if (attributes == null) {
                throw new IllegalStateException("RateLimit requires an HTTP request");
            }
            principal = clientIpResolver.resolve(attributes.getRequest());
        } else {
            User user = UserContextUtils.getUser();
            if (user == null || StringTools.isEmpty(user.getUserId())) {
                throw new AppException("操作过于频繁，请稍后再试");
            }
            principal = user.getUserId();
        }
        String key = "rate:" + rateLimit.action() + ":" + principal;
        if (!redisUtils.tryInc(key, rateLimit.limit(), rateLimit.windowSeconds())) {
            throw new AppException(rateLimit.message());
        }
        return joinPoint.proceed();
    }
}
