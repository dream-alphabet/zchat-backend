package code.dream.zchat.utils;

import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import code.dream.zchat.entity.po.User;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

import static code.dream.zchat.constants.Constants.*;

/**
 * redis工具类
 */
@Component
@RequiredArgsConstructor
public class RedisUtils {
    // 同一 token 的 TTL 检查最多每分钟一次，避免每个 API 请求都多一次 Redis 往返
    private static final long TOKEN_TTL_CHECK_INTERVAL_MS = 60_000L;
    private final StringRedisTemplate redisTemplate;
    private final ConcurrentHashMap<String, Long> tokenTtlCheckedAt = new ConcurrentHashMap<>();

    /**
     * 将验证码存入redis
     * @param captchaKey 验证码key
     * @param result 验证码结果
     */
    public void setCaptcha(String captchaKey, String result) {
        redisTemplate.opsForValue().set(CAPTCHA_KEY + captchaKey, result, CAPTCHA_EXPIRE_TIME, TimeUnit.SECONDS);
    }

    /**
     * 校验并一次性消费验证码
     * @param captchaKey 验证码key
     * @return 验证码结果
     */
    public String consumeCaptcha(String captchaKey) {
        return redisTemplate.opsForValue().getAndDelete(CAPTCHA_KEY + captchaKey);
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
        tokenTtlCheckedAt.remove(token);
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
        // 不把密码哈希写入 Redis 会话
        User safeUser = new User();
        org.springframework.beans.BeanUtils.copyProperties(user, safeUser);
        safeUser.setPassword(null);
        redisTemplate.opsForValue().set(TOKEN_REDIS_KEY + token, JSONUtil.toJsonStr(safeUser), TOKEN_EXPIRE_TIME, TimeUnit.SECONDS);
        redisTemplate.opsForValue().set(USER_TOKEN_KEY + user.getUserId(), token, TOKEN_EXPIRE_TIME, TimeUnit.SECONDS);
    }

    /**
     * token TTL 低于阈值时才续期，避免每个请求都写 Redis
     */
    public void refreshTokenIfNeeded(User user, String token) {
        long now = System.currentTimeMillis();
        Long lastChecked = tokenTtlCheckedAt.get(token);
        if (lastChecked != null && now - lastChecked < TOKEN_TTL_CHECK_INTERVAL_MS) {
            return;
        }
        if (tokenTtlCheckedAt.size() > 10000) {
            tokenTtlCheckedAt.entrySet().removeIf(e -> now - e.getValue() >= TOKEN_TTL_CHECK_INTERVAL_MS);
        }
        tokenTtlCheckedAt.put(token, now);
        Long ttl = redisTemplate.getExpire(TOKEN_REDIS_KEY + token, TimeUnit.SECONDS);
        // key 不存在（ttl<0，可能刚被 logout 删除）时不重建，避免复活已退出登录的 token
        if (ttl != null && ttl > 0 && ttl < 24 * 60 * 60) {
            refreshToken(user, token);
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
        // 响铃阶段锁 120 秒（长于客户端 60 秒响铃超时，覆盖慢接听），收到 answer/established 后再延长
        return Boolean.TRUE.equals(redisTemplate.opsForValue().setIfAbsent(
                RTC_LOCK + userId, data.toString(), 120, TimeUnit.SECONDS));
    }

    /**
     * 通话接通后把双方锁延长到 2 小时
     */
    public void extendRtcLock(String userId) {
        redisTemplate.expire(RTC_LOCK + userId, 2, TimeUnit.HOURS);
    }

    /**
     * 读取音视频通话锁（不删除）
     * @param userId 用户id
     * @return 通话锁数据
     */
    public String getRtcLock(String userId) {
        return redisTemplate.opsForValue().get(RTC_LOCK + userId);
    }

    /**
     * 短时占位，用于防止并发登录等场景
     * @return 是否占位成功
     */
    public boolean trySet(String key, String value, long expireSeconds) {
        return Boolean.TRUE.equals(redisTemplate.opsForValue().setIfAbsent(key, value, expireSeconds, TimeUnit.SECONDS));
    }

    /**
     * 清除并发登录短锁（退出登录时调用，允许立即重新登录）
     */
    public void removeLoginLock(String userId) {
        redisTemplate.delete(LOGIN_LOCK_KEY + userId);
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
        redisTemplate.opsForValue().set(RTC_START_TIME_KEY + sessionId, data.toString(), 24, TimeUnit.HOURS);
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
    private static final org.springframework.data.redis.core.script.DefaultRedisScript<Long> TRY_INC_SCRIPT =
            new org.springframework.data.redis.core.script.DefaultRedisScript<>(
                    "local c = redis.call('incr', KEYS[1]); "
                            + "if c == 1 then redis.call('expire', KEYS[1], ARGV[1]) end; "
                            + "return c", Long.class);

    public boolean tryInc(String key, int limit, long expireSeconds) {
        Long count = redisTemplate.execute(TRY_INC_SCRIPT, java.util.List.of(key), String.valueOf(expireSeconds));
        return count != null && count <= limit;
    }

    private static final org.springframework.data.redis.core.script.DefaultRedisScript<Long> DECR_IF_EXISTS_SCRIPT =
            new org.springframework.data.redis.core.script.DefaultRedisScript<>(
                    "if redis.call('exists', KEYS[1]) == 1 then return redis.call('decr', KEYS[1]) end; "
                            + "return 0", Long.class);

    /**
     * 计数回退（仅递减已存在的 key，保留原 TTL，避免生成无过期时间的负数计数）
     */
    public void decr(String key) {
        redisTemplate.execute(DECR_IF_EXISTS_SCRIPT, java.util.List.of(key));
    }
}
