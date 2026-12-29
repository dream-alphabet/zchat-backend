package code.dream.zchat.controller;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class UserControllerTrustedProxyTest {

    @Test
    void onlyLoopbackAndConfiguredProxiesAreTrusted() {
        List<String> proxies = List.of("172.28.0.11");

        assertThat(UserController.matchesTrustedProxy("127.0.0.1", proxies)).isTrue();
        assertThat(UserController.matchesTrustedProxy("172.28.0.11", proxies)).isTrue();
        // 同网段其他地址不再视为可信代理，防止伪造 X-Real-IP 绕过限流
        assertThat(UserController.matchesTrustedProxy("172.28.0.12", proxies)).isFalse();
        assertThat(UserController.matchesTrustedProxy("172.16.0.5", proxies)).isFalse();
        assertThat(UserController.matchesTrustedProxy("172.28.0.11", List.of())).isFalse();
        assertThat(UserController.matchesTrustedProxy("172.28.0.11", null)).isFalse();
        assertThat(UserController.matchesTrustedProxy("999.999.999.999", proxies)).isFalse();
    }
}
