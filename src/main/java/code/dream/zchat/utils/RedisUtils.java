package code.dream.zchat.utils;

import cn.hutool.json.JSONUtil;
import code.dream.zchat.entity.po.User;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

import static code.dream.zchat.constants.Constants.*;

/**
 * redis工具类
 */
@Component
@RequiredArgsConstructor
public class RedisUtils {
    private final StringRedisTemplate redisTemplate;

    /**
     * 获取用户信息
     * @param token token
     * @return 用户信息
     */
    public String getUserInfo(String token) {
        return redisTemplate.opsForValue().get(TOKEN_REDIS_KEY + token);
    }

    /**
     * 设置用户信息
     * @param token token
     * @param user 用户信息
     */
    public void setUserInfo(String token, User user) {
        redisTemplate.opsForValue().set(TOKEN_REDIS_KEY + token, JSONUtil.toJsonStr(user), TOKEN_EXPIRE_TIME, TimeUnit.SECONDS);
    }

    /**
     * 删除用户信息
     * @param token token
     */
    public void removeUserInfo(String token) {
        redisTemplate.delete(TOKEN_REDIS_KEY + token);
    }

    /**
     * 设置用户持有的token
     * @param userId 用户id
     * @param token token
     */
    public void setUserToken(String userId, String token) {
        redisTemplate.opsForValue().set(USER_TOKEN_KEY + userId, token, TOKEN_EXPIRE_TIME, TimeUnit.SECONDS);
    }

    /**
     * 获取用户持有的token
     * @param userId 用户id
     * @return token
     */
    public String getUserToken(String userId) {
        return redisTemplate.opsForValue().get(USER_TOKEN_KEY + userId);
    }

    /**
     * 删除用户持有的token
     * @param userId 用户id
     */
    public void removeUserToken(String userId) {
        String token = getUserToken(userId);
        // token存在
        if (!StringTools.isEmpty(token)) {
            // 删除登录凭证
            redisTemplate.delete(USER_TOKEN_KEY + userId);
            removeUserInfo(token);
        }
    }

    /**
     * 保存心跳
     * @param userId 用户id
     */
    public void saveHeartbeat(String userId) {
        redisTemplate.opsForValue().set(HEARTBEAT_KEY + userId, String.valueOf(System.currentTimeMillis()), HEARTBEAT_EXPIRE_TIME, TimeUnit.SECONDS);
    }

    /**
     * 删除心跳
     * @param userId 用户id
     */
    public void removeHeartbeat(String userId) {
        redisTemplate.delete(HEARTBEAT_KEY + userId);
    }

    /**
     * 获取心跳
     * @param userId 用户id
     * @return 心跳
     */
    public String getHeartbeat(String userId) {
        return redisTemplate.opsForValue().get(HEARTBEAT_KEY + userId);
    }
}
