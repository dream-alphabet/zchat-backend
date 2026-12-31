package code.dream.zchat.utils;

import code.dream.zchat.constants.Constants;
import code.dream.zchat.entity.po.User;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 真实 Redis 的低层脚本测试，与 MySQL 集成测试一样用环境变量开关。
 * 需要 ZCHAT_REDIS_TEST_HOST；可选 ZCHAT_REDIS_TEST_PORT、ZCHAT_REDIS_TEST_PASSWORD、ZCHAT_REDIS_TEST_DB（默认 15）。
 */
@EnabledIfEnvironmentVariable(named = "ZCHAT_REDIS_TEST_HOST", matches = ".+")
class RedisUtilsTest {
    private static LettuceConnectionFactory factory;
    private static StringRedisTemplate template;
    private RedisUtils redisUtils;

    @BeforeAll
    static void connect() {
        String host = System.getenv("ZCHAT_REDIS_TEST_HOST");
        String port = System.getenv().getOrDefault("ZCHAT_REDIS_TEST_PORT", "6379");
        factory = new LettuceConnectionFactory(host, Integer.parseInt(port));
        String password = System.getenv("ZCHAT_REDIS_TEST_PASSWORD");
        if (password != null && !password.isEmpty()) {
            factory.setPassword(password);
        }
        factory.setDatabase(Integer.parseInt(System.getenv().getOrDefault("ZCHAT_REDIS_TEST_DB", "15")));
        factory.afterPropertiesSet();
        template = new StringRedisTemplate(factory);
        template.afterPropertiesSet();
    }

    @AfterAll
    static void close() {
        if (factory != null) {
            factory.destroy();
        }
    }

    @BeforeEach
    void setUp() {
        redisUtils = new RedisUtils(template);
    }

    // 限流计数首次设置 TTL；decr 回退后保留 TTL
    @Test
    void rateLimitSetsTtlAndDecrKeepsIt() {
        String key = "test:rate:" + UUID.randomUUID();
        try {
            assertThat(redisUtils.tryInc(key, 2, 60)).isTrue();
            assertThat(redisUtils.tryInc(key, 2, 60)).isTrue();
            assertThat(redisUtils.tryInc(key, 2, 60)).isFalse();
            assertThat(template.getExpire(key)).isBetween(1L, 60L);

            redisUtils.decr(key);
            assertThat(template.opsForValue().get(key)).isEqualTo("2");
            assertThat(template.getExpire(key)).isBetween(1L, 60L);
        } finally {
            template.delete(key);
        }
    }

    // 已注销（key 被删）的 token 不能被续期脚本重新创建
    @Test
    void refreshTokenDoesNotResurrectDeletedToken() {
        User user = new User();
        user.setUserId("U1");
        String token = "test-token-" + UUID.randomUUID();
        try {
            redisUtils.refreshToken(user, token);
            redisUtils.removeUserInfo(token);
            redisUtils.refreshTokenIfNeeded(user, token);
            assertThat(template.hasKey(Constants.TOKEN_REDIS_KEY + token)).isFalse();
        } finally {
            template.delete(Constants.USER_TOKEN_KEY + "U1");
            template.delete(Constants.TOKEN_REDIS_KEY + token);
        }
    }

    // TTL 低于阈值时续期到 7 天
    @Test
    void refreshTokenExtendsSoonExpiringToken() {
        User user = new User();
        user.setUserId("U2");
        String token = "test-token-" + UUID.randomUUID();
        try {
            redisUtils.refreshToken(user, token);
            template.expire(Constants.TOKEN_REDIS_KEY + token, Duration.ofSeconds(10));
            redisUtils.refreshTokenIfNeeded(user, token);
            assertThat(template.getExpire(Constants.TOKEN_REDIS_KEY + token)).isGreaterThan(1000L);
        } finally {
            template.delete(Constants.USER_TOKEN_KEY + "U2");
            template.delete(Constants.TOKEN_REDIS_KEY + token);
        }
    }

    // 预留 key 保证回滚只递减自己的窗口：旧预留/错误预留不能影响新扣费
    @Test
    void reservedQuotaRefundsOnlyMatchingReservation() {
        String key = "test:quota:reserved:" + UUID.randomUUID();
        String reservation = "test:quota:reserved:refund:" + UUID.randomUUID();
        String reservation2 = "test:quota:reserved:refund2:" + UUID.randomUUID();
        String wrongReservation = "test:quota:reserved:wrong:" + UUID.randomUUID();
        String missing = "test:quota:reserved:missing:" + UUID.randomUUID();
        try {
            assertThat(redisUtils.tryAddQuota(key, reservation, 100, 100, 60)).isTrue();
            assertThat(template.getExpire(key)).isBetween(1L, 60L);
            assertThat(template.getExpire(reservation)).isBetween(1L, 60L);
            assertThat(redisUtils.tryAddQuota(key, reservation, 1, 100, 60)).isFalse();
            assertThat(template.opsForValue().get(key)).isEqualTo("100");

            redisUtils.refundQuota(key, wrongReservation, 100);
            assertThat(template.opsForValue().get(key)).isEqualTo("100");
            assertThat(template.hasKey(reservation)).isTrue();

            redisUtils.refundQuota(key, reservation, 40);
            assertThat(template.opsForValue().get(key)).isEqualTo("60");
            assertThat(template.hasKey(reservation)).isFalse();

            redisUtils.refundQuota(key, reservation, 60);
            assertThat(template.opsForValue().get(key)).isEqualTo("60");

            assertThat(redisUtils.tryAddQuota(key, reservation2, 40, 100, 60)).isTrue();
            assertThat(template.opsForValue().get(key)).isEqualTo("100");
            assertThat(template.getExpire(key)).isBetween(1L, 60L);
            redisUtils.refundQuota(key, reservation2, 100);
            assertThat(template.hasKey(key)).isFalse();
            assertThat(template.hasKey(reservation2)).isFalse();

            redisUtils.refundQuota(missing, wrongReservation, 10);
            assertThat(template.hasKey(missing)).isFalse();
        } finally {
            template.delete(key);
            template.delete(reservation);
            template.delete(reservation2);
            template.delete(wrongReservation);
        }
    }
}
