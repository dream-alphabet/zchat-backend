package code.dream.zchat.utils;

import cn.hutool.json.JSONObject;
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
     * 将验证码存入redis
     * @param captchaKey 验证码key
     * @param result 验证码结果
     */
    public void setCaptcha(String captchaKey, String result) {
        redisTemplate.opsForValue().set(CAPTCHA_KEY + captchaKey, result, CAPTCHA_EXPIRE_TIME, TimeUnit.SECONDS);
    }

    /**
     * 获取验证码结果
     * @param captchaKey 验证码key
     * @return 验证码结果
     */
    public String getCaptcha(String captchaKey) {
        return redisTemplate.opsForValue().get(CAPTCHA_KEY + captchaKey);
    }

    /**
     * 获取用户信息
     * @param token token
     * @return 用户信息
     */
    public String getUserInfo(String token) {
        return redisTemplate.opsForValue().get(TOKEN_REDIS_KEY + token);
    }

    /**
     * 删除用户信息
     * @param token token
     */
    public void removeUserInfo(String token) {
        redisTemplate.delete(TOKEN_REDIS_KEY + token);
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
     * 刷新token ttl
     * @param user 用户信息
     * @param token token
     */
    public void refreshToken(User user, String token) {
        redisTemplate.opsForValue().set(TOKEN_REDIS_KEY + token, JSONUtil.toJsonStr(user), TOKEN_EXPIRE_TIME, TimeUnit.SECONDS);
        redisTemplate.opsForValue().set(USER_TOKEN_KEY + user.getUserId(), token, TOKEN_EXPIRE_TIME, TimeUnit.SECONDS);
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

    /**
     * 尝试音视频通话加锁(一个用户同时只能跟一个人通话)
     * @param userId 用户id
     * @param sessionId 会话id
     * @param contactId 联系人id
     * @return 是否加锁成功
     */
    public boolean tryRtcLock(String userId, String sessionId, String contactId) {
        JSONObject data = new JSONObject();
        data.set("sessionId", sessionId);
        data.set("contactId", contactId);
        return Boolean.TRUE.equals(redisTemplate.opsForValue().setIfAbsent(RTC_LOCK + userId, data.toString()));
    }

    /**
     * 音视频通话解锁
     * @param userId 用户id
     * @return 记录的通话数据
     */
    public String rtcUnlock(String userId) {
        String data = redisTemplate.opsForValue().get(RTC_LOCK + userId);
        redisTemplate.delete(RTC_LOCK + userId);
        return data;
    }

    /**
     * 记录音视频通话开始时间
     * @param sessionId 会话id
     * @param messageId 消息id
     */
    public void setRtcStartTime(String sessionId, Object messageId) {
        JSONObject data = new JSONObject();
        data.set("messageId", messageId);
        data.set("startTime", System.currentTimeMillis());
        redisTemplate.opsForValue().set(RTC_START_TIME_KEY + sessionId, data.toString());
    }

    /**
     * 删除音视频通话开始时间
     * @param sessionId 会话id
     */
    public String removeRtcStartTime(String sessionId) {
        String data = redisTemplate.opsForValue().get(RTC_START_TIME_KEY + sessionId);
        redisTemplate.delete(RTC_START_TIME_KEY + sessionId);
        return data;
    }

    /**
     * 限流计数(第一次调用时设置过期时间)
     * @param key 计数key
     * @param limit 上限
     * @param expireSeconds 过期时间(秒)
     * @return 是否在限制内
     */
    public boolean tryInc(String key, int limit, long expireSeconds) {
        Long count = redisTemplate.opsForValue().increment(key);
        if (count != null && count == 1) {
            redisTemplate.expire(key, expireSeconds, TimeUnit.SECONDS);
        }
        return count != null && count <= limit;
    }
}
