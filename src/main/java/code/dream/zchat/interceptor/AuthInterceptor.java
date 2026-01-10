package code.dream.zchat.interceptor;

import cn.hutool.json.JSONUtil;
import code.dream.zchat.entity.po.User;
import code.dream.zchat.utils.StringTools;
import code.dream.zchat.utils.UserContextUtils;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.lang.NonNull;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import static code.dream.zchat.entity.constants.Constants.TOKEN_HEADER;
import static code.dream.zchat.entity.constants.Constants.TOKEN_REDIS_KEY;

/**
 * 鉴权拦截器
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AuthInterceptor implements HandlerInterceptor {
    private final StringRedisTemplate redisTemplate;

    @Override
    public boolean preHandle(@NonNull HttpServletRequest request, @NonNull HttpServletResponse response, @NonNull Object handler) {
        // 如果不是动态方法
        if (!(handler instanceof HandlerMethod handlerMethod)) {
            // 直接放行
            return true;
        }
        // 从请求头中获取token
        String token = request.getHeader(TOKEN_HEADER);
        log.info("登录校验, token: {}", token);
        boolean allowPass = hasAllowPass(handlerMethod);
        // token为空根据是否有AllowPass注解返回
        if (StringTools.isEmpty(token)) {
            if (!allowPass) {
                response.setStatus(401);
            }
            return allowPass;
        }
        String userInfo = redisTemplate.opsForValue().get(TOKEN_REDIS_KEY + token);
        if (StringTools.isEmpty(userInfo)) {
            if (!allowPass) {
                response.setStatus(401);
            }
            return allowPass;
        }
        try {
            // 解析userInfo
            User user = JSONUtil.toBean(userInfo, User.class);
            UserContextUtils.setUser(user);
            return true;
        } catch (Exception e) {
            // 解析登录用户信息失败
            log.error("解析登录用户信息失败, userInfo: {}", userInfo);
            if (!allowPass) {
                response.setStatus(401);
            }
            return allowPass;
        }
    }

    @Override
    public void afterCompletion(@NonNull HttpServletRequest request, @NonNull HttpServletResponse response, @NonNull Object handler, Exception ex) {
        // 请求完成之后删除用户信息
        UserContextUtils.removeUser();
    }

    // 判断是否含有@AllowPass注解
    private boolean hasAllowPass(HandlerMethod handlerMethod) {
        // 获取方法上的注解
        AllowPass methodAllowPass = handlerMethod.getMethodAnnotation(AllowPass.class);
        // 如果方法上有@AllowPass注解
        if (methodAllowPass != null) {
            return methodAllowPass.value();
        }
        // 获取类上的注解
        AllowPass classAllowPass = handlerMethod.getBeanType().getAnnotation(AllowPass.class);
        // 类上有@AllowPass注解且值为true，则放行
        return classAllowPass != null && classAllowPass.value();
    }
}
