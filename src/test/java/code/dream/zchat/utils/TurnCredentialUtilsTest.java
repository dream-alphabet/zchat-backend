package code.dream.zchat.utils;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class TurnCredentialUtilsTest {

    // coturn use-auth-secret 标准算法：username=过期时间:userId，credential=Base64(HMAC-SHA1(secret, username))
    @Test
    void buildsRestApiCredential() {
        Map<String, Object> res = TurnCredentialUtils.build("ZcTurnTestSecret", "U1", 1700000000L);
        assertThat(res.get("username")).isEqualTo("1700000000:U1");
        assertThat(res.get("credential")).isEqualTo("fIK03u6xLsxLCoROyFJvCx0zWCs=");
        assertThat(res.get("ttl")).isEqualTo(300);
    }
}
