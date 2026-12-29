package code.dream.zchat.utils;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;

/**
 * TURN REST API 临时凭证：coturn use-auth-secret 模式下 username=过期时间戳:userId，
 * credential=Base64(HMAC-SHA1(sharedSecret, username))
 */
public final class TurnCredentialUtils {
    private TurnCredentialUtils() {
    }

    public static Map<String, Object> build(String secret, String userId, long expireEpochSeconds) {
        String username = expireEpochSeconds + ":" + userId;
        try {
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA1"));
            String credential = Base64.getEncoder().encodeToString(
                    mac.doFinal(username.getBytes(StandardCharsets.UTF_8)));
            return Map.of("username", username, "credential", credential, "ttl", 300);
        } catch (Exception e) {
            throw new IllegalStateException("TURN 凭证生成失败", e);
        }
    }
}
