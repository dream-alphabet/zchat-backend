package code.dream.zchat.utils;

import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import code.dream.zchat.entity.po.User;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.util.List;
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
    private static final DefaultRedisScript<Long> REMOVE_USER_TOKEN_IF_MATCHES_SCRIPT = new DefaultRedisScript<>(
            "local current = redis.call('get', KEYS[1]); redis.call('del', KEYS[2]); "
                    + "if current == ARGV[1] then redis.call('del', KEYS[1]); return 1 end; return 0",
            Long.class);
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
     * 仅当 token 仍是该用户当前登录凭证时删除用户映射；旧 token 的退出不能踢掉新登录
     * @param userId 用户id
     * @param expectedToken 当前请求携带的token
     * @return 是否删除了当前用户映射
     */
    public boolean removeUserTokenIfMatches(String userId, String expectedToken) {
        if (StringTools.isEmpty(userId) || StringTools.isEmpty(expectedToken)) {
            return false;
        }
        Long removed = redisTemplate.execute(REMOVE_USER_TOKEN_IF_MATCHES_SCRIPT,
                List.of(USER_TOKEN_KEY + userId, TOKEN_REDIS_KEY + expectedToken), expectedToken);
        tokenTtlCheckedAt.remove(expectedToken);
        return removed != null && removed > 0;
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
     * 条件判断和延长都在同一个 Lua 脚本里完成：key 已被 logout 删除时不会重建，避免复活已退出的 token。
     * KEYS[1] = token 用户信息 key，KEYS[2] = userId -> token 索引 key（两者一起延长，避免退出登录时找不到 token 删除）
     */
    private static final org.springframework.data.redis.core.script.DefaultRedisScript<Long> REFRESH_TOKEN_TTL_IF_EXISTS_SCRIPT =
            new org.springframework.data.redis.core.script.DefaultRedisScript<>(
                    "if redis.call('exists', KEYS[1]) == 1 and redis.call('ttl', KEYS[1]) < tonumber(ARGV[1]) then "
                            + "redis.call('expire', KEYS[1], ARGV[2]) "
                            + "if redis.call('exists', KEYS[2]) == 1 then redis.call('expire', KEYS[2], ARGV[2]) end "
                            + "return 1 end; return 0", Long.class);

    public void refreshTokenIfNeeded(User user, String token) {
        long now = System.currentTimeMillis();
        Long lastChecked = tokenTtlCheckedAt.get(token);
        if (lastChecked != null && now - lastChecked < TOKEN_TTL_CHECK_INTERVAL_MS) {
            return;
        }
        if (tokenTtlCheckedAt.size() > 10000) {
            // 每次只清一小批过期项，避免一次全表扫描造成尖刺；清不动说明全是活跃 token，淘汰最久未检查的 1000 条
            tokenTtlCheckedAt.entrySet().stream()
                    .filter(e -> now - e.getValue() >= TOKEN_TTL_CHECK_INTERVAL_MS)
                    .limit(100)
                    .forEach(e -> tokenTtlCheckedAt.remove(e.getKey(), e.getValue()));
            if (tokenTtlCheckedAt.size() > 10000) {
                java.util.List<java.util.Map.Entry<String, Long>> entries =
                        new java.util.ArrayList<>(tokenTtlCheckedAt.entrySet());
                entries.sort(java.util.Comparator.comparingLong(java.util.Map.Entry::getValue));
                // 一次性淘汰到约 9000 条，留出滞回空间，避免之后每新增 1 个 token 就再全量排序
                int removeCount = Math.min(1000, entries.size() - 9000);
                for (int i = 0; i < removeCount; i++) {
                    java.util.Map.Entry<String, Long> entry = entries.get(i);
                    tokenTtlCheckedAt.remove(entry.getKey(), entry.getValue());
                }
            }
        }
        tokenTtlCheckedAt.put(token, now);
        redisTemplate.execute(REFRESH_TOKEN_TTL_IF_EXISTS_SCRIPT,
                java.util.List.of(TOKEN_REDIS_KEY + token, USER_TOKEN_KEY + user.getUserId()),
                String.valueOf(24 * 60 * 60), String.valueOf(TOKEN_EXPIRE_TIME));
    }

    // 心跳值格式为 generation:connectionId:token，旧连接迟到的写入不能覆盖新连接
    private static final DefaultRedisScript<Long> SAVE_HEARTBEAT_IF_NEWER_SCRIPT = new DefaultRedisScript<>(
            "local current = redis.call('get', KEYS[1]); "
                    + "local newGen = tonumber(ARGV[2]); "
                    + "if current then local currentGen = tonumber(string.match(current, '^(%d+):')); "
                    + "if currentGen and newGen and currentGen > newGen then return 0 end end; "
                    + "redis.call('set', KEYS[1], ARGV[1], 'EX', ARGV[3]); return 1",
            Long.class);

    private static final DefaultRedisScript<Long> REMOVE_HEARTBEAT_IF_TOKEN_MATCHES_SCRIPT = new DefaultRedisScript<>(
            "local current = redis.call('get', KEYS[1]); "
                    + "if not current then return 0 end; "
                    + "local first = string.find(current, ':', 1, true); "
                    + "if not first then return 0 end; "
                    + "local second = string.find(current, ':', first + 1, true); "
                    + "if not second then return 0 end; "
                    + "if string.sub(current, second + 1) == ARGV[1] then redis.call('del', KEYS[1]); return 1 end; "
                    + "return 0",
            Long.class);

    /**
     * 保存心跳；仅当新连接代次不旧于 Redis 中的心跳时才覆盖
     */
    public void saveHeartbeat(String userId, String heartbeatValue, long generation) {
        redisTemplate.execute(SAVE_HEARTBEAT_IF_NEWER_SCRIPT,
                List.of(HEARTBEAT_KEY + userId), heartbeatValue,
                String.valueOf(generation), String.valueOf(HEARTBEAT_EXPIRE_TIME));
    }

    /**
     * 删除心跳
     * @param userId 用户id
     */
    public void removeHeartbeat(String userId) {
        redisTemplate.delete(HEARTBEAT_KEY + userId);
    }

    /**
     * 仅当心跳仍属于指定连接时删除，避免旧连接清理误删新连接的心跳
     */
    public boolean removeHeartbeatIfMatches(String userId, String expectedValue) {
        return removeKeyIfValueMatches(HEARTBEAT_KEY + userId, expectedValue);
    }

    /**
     * 无活动连接时按旧 token 条件删除心跳，不能删掉已经重新登录的新 token 心跳
     */
    public boolean removeHeartbeatIfTokenMatches(String userId, String expectedToken) {
        if (StringTools.isEmpty(userId) || StringTools.isEmpty(expectedToken)) {
            return false;
        }
        Long removed = redisTemplate.execute(REMOVE_HEARTBEAT_IF_TOKEN_MATCHES_SCRIPT,
                List.of(HEARTBEAT_KEY + userId), expectedToken);
        return removed != null && removed > 0;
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
     * 尝试音视频通话加锁(一个用户同时只能跟一个人通话)，成功时返回写入的锁值，失败返回 null。
     * 调用方回滚释放时直接用返回值，不再重新 getRtcLock，避免读到别人的新锁
     */
    public String tryRtcLockReturningValue(String userId, String sessionId, String contactId, Long callMessageId) {
        JSONObject data = new JSONObject();
        data.set("sessionId", sessionId);
        data.set("contactId", contactId);
        // 本次通话消息id：连续两次相同双方的通话 sessionId 相同，靠它区分新旧通话，丢弃旧通话迟到信令
        data.set("callMessageId", callMessageId);
        // 锁唯一标识：区分旧锁与新锁
        data.set("token", java.util.UUID.randomUUID().toString());
        String lockValue = data.toString();
        // 响铃阶段锁 120 秒（长于客户端 60 秒响铃超时，覆盖慢接听），收到 answer/established 后再延长
        return Boolean.TRUE.equals(redisTemplate.opsForValue().setIfAbsent(
                RTC_LOCK + userId, lockValue, 120, TimeUnit.SECONDS)) ? lockValue : null;
    }

    private static final org.springframework.data.redis.core.script.DefaultRedisScript<Long> RTC_EXTEND_IF_EQUALS_SCRIPT =
            new org.springframework.data.redis.core.script.DefaultRedisScript<>(
                    "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('expire', KEYS[1], ARGV[2]) end; "
                            + "return 0", Long.class);

    /**
     * 仅当锁值仍与校验时一致才续期，避免旧信令给新通话续期
     */
    public boolean rtcExtendIfEquals(String userId, String expectedData) {
        if (StringTools.isEmpty(expectedData)) {
            return false;
        }
        Long extended = redisTemplate.execute(RTC_EXTEND_IF_EQUALS_SCRIPT,
                java.util.List.of(RTC_LOCK + userId), expectedData, String.valueOf(2 * 60 * 60));
        return extended != null && extended > 0;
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

    public boolean removeLoginLockIfValue(String userId, String expectedValue) {
        return removeKeyIfValueMatches(LOGIN_LOCK_KEY + userId, expectedValue);
    }

    public boolean removeKeyIfValueMatches(String key, String expectedValue) {
        if (expectedValue == null) {
            return false;
        }
        Long removed = redisTemplate.execute(REMOVE_KEY_IF_VALUE_MATCHES_SCRIPT,
                List.of(key), expectedValue);
        return removed != null && removed > 0;
    }

    private static final org.springframework.data.redis.core.script.DefaultRedisScript<Long> REMOVE_KEY_IF_VALUE_MATCHES_SCRIPT =
            new org.springframework.data.redis.core.script.DefaultRedisScript<>(
                    "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) end; return 0",
                    Long.class);

    private static final org.springframework.data.redis.core.script.DefaultRedisScript<Long> RTC_UNLOCK_IF_EQUALS_SCRIPT =
            new org.springframework.data.redis.core.script.DefaultRedisScript<>(
                    "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) end; "
                            + "return 0", Long.class);

    /**
     * 仅当锁值仍是之前读到的值时才删除，避免旧挂断请求/断线清理删掉新通话的锁
     */
    public boolean rtcUnlockIfEquals(String userId, String expectedData) {
        if (StringTools.isEmpty(expectedData)) {
            return false;
        }
        Long removed = redisTemplate.execute(RTC_UNLOCK_IF_EQUALS_SCRIPT,
                java.util.List.of(RTC_LOCK + userId), expectedData);
        return removed != null && removed > 0;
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

    private static final org.springframework.data.redis.core.script.DefaultRedisScript<String> REMOVE_RTC_START_TIME_IF_LOCK_MATCHES_SCRIPT =
            new org.springframework.data.redis.core.script.DefaultRedisScript<>(
                    "if redis.call('get', KEYS[1]) ~= ARGV[1] then return nil end; "
                            + "local data = redis.call('get', KEYS[2]); if not data then return nil end; "
                            + "if ARGV[2] ~= '' then local ok, obj = pcall(cjson.decode, data); "
                            + "if not ok or type(obj) ~= 'table' or tostring(obj['messageId']) ~= ARGV[2] then return nil end end; "
                            + "redis.call('del', KEYS[2]); return data", String.class);

    /**
     * 仅当用户通话锁仍是旧锁且（若提供）开始时间属于同一通话时，原子读取并删除开始时间，
     * 避免旧挂断/断线清理误删重连后新通话的开始时间。
     */
    public String removeRtcStartTimeIfLockMatches(String userId, String expectedLock,
                                                  String sessionId, Long callMessageId) {
        if (StringTools.isEmpty(userId) || StringTools.isEmpty(expectedLock)
                || StringTools.isEmpty(sessionId)) {
            return null;
        }
        return redisTemplate.execute(REMOVE_RTC_START_TIME_IF_LOCK_MATCHES_SCRIPT,
                java.util.List.of(RTC_LOCK + userId, RTC_START_TIME_KEY + sessionId),
                expectedLock, callMessageId == null ? "" : String.valueOf(callMessageId));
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

    /**
     * 按用户扣配额，并为本次扣费写入一个与当前窗口同 TTL 的预留 key；
     * 回滚必须同时匹配预留 key，旧窗口的退款不会扣到新窗口的额度
     */
    private static final org.springframework.data.redis.core.script.DefaultRedisScript<Long> TRY_ADD_QUOTA_RESERVED_SCRIPT =
            new org.springframework.data.redis.core.script.DefaultRedisScript<>(
                    "local c = redis.call('incrby', KEYS[1], ARGV[1]); "
                            + "if c == tonumber(ARGV[1]) then redis.call('expire', KEYS[1], ARGV[2]) end; "
                            + "if c > tonumber(ARGV[3]) then redis.call('decrby', KEYS[1], ARGV[1]); return 0 end; "
                            + "local ttl = redis.call('pttl', KEYS[1]); "
                            + "if ttl < 0 then redis.call('expire', KEYS[1], ARGV[2]); ttl = tonumber(ARGV[2]) * 1000 end; "
                            + "if ttl > 0 then redis.call('set', KEYS[2], '1', 'PX', ttl) end; "
                            + "return 1", Long.class);

    public boolean tryAddQuota(String key, String reservationKey, long bytes,
                               long limitBytes, long expireSeconds) {
        if (bytes <= 0) {
            return true;
        }
        Long added = redisTemplate.execute(TRY_ADD_QUOTA_RESERVED_SCRIPT,
                java.util.List.of(key, reservationKey),
                String.valueOf(bytes), String.valueOf(expireSeconds), String.valueOf(limitBytes));
        return added != null && added > 0;
    }

    /**
     * 退回配额（原子）：只有预留 key 仍存在才递减，减到 0 删除配额 key，保留原 TTL
     */
    private static final org.springframework.data.redis.core.script.DefaultRedisScript<Long> REFUND_QUOTA_RESERVED_SCRIPT =
            new org.springframework.data.redis.core.script.DefaultRedisScript<>(
                    "if redis.call('exists', KEYS[1]) == 1 and redis.call('exists', KEYS[2]) == 1 then "
                            + "redis.call('del', KEYS[2]); "
                            + "local v = redis.call('decrby', KEYS[1], ARGV[1]); "
                            + "if v <= 0 then redis.call('del', KEYS[1]); return 0 end; "
                            + "return v end; return 0", Long.class);

    public void refundQuota(String key, String reservationKey, long bytes) {
        if (bytes <= 0) {
            return;
        }
        redisTemplate.execute(REFUND_QUOTA_RESERVED_SCRIPT,
                java.util.List.of(key, reservationKey), String.valueOf(bytes));
    }
}
