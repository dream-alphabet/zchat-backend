package code.dream.zchat.controller;

import code.dream.zchat.config.AppConfigProperties;
import code.dream.zchat.utils.ClientIpResolver;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class UserControllerTrustedProxyTest {

    @Test
    void onlyLoopbackAndConfiguredProxiesAreTrusted() {
        List<String> proxies = List.of("172.28.0.11");

        assertThat(ClientIpResolver.matchesTrustedProxy("127.0.0.1", proxies)).isTrue();
        assertThat(ClientIpResolver.matchesTrustedProxy("172.28.0.11", proxies)).isTrue();
        // 同网段其他地址不再视为可信代理，防止伪造 X-Real-IP 绕过限流
        assertThat(ClientIpResolver.matchesTrustedProxy("172.28.0.12", proxies)).isFalse();
        assertThat(ClientIpResolver.matchesTrustedProxy("172.16.0.5", proxies)).isFalse();
        assertThat(ClientIpResolver.matchesTrustedProxy("172.28.0.11", List.of())).isFalse();
        assertThat(ClientIpResolver.matchesTrustedProxy("172.28.0.11", null)).isFalse();
        assertThat(ClientIpResolver.matchesTrustedProxy("999.999.999.999", proxies)).isFalse();
    }

    @Test
    void resolveOnlyUsesHeadersFromTrustedProxy() {
        AppConfigProperties properties = mock(AppConfigProperties.class);
        when(properties.getTrustedProxies()).thenReturn(List.of("172.28.0.11"));
        ClientIpResolver resolver = new ClientIpResolver(properties);

        MockHttpServletRequest trusted = new MockHttpServletRequest();
        trusted.setRemoteAddr("172.28.0.11");
        trusted.addHeader("X-Real-IP", "1.2.3.4");
        assertThat(resolver.resolve(trusted)).isEqualTo("1.2.3.4");

        MockHttpServletRequest direct = new MockHttpServletRequest();
        direct.setRemoteAddr("172.28.0.12");
        direct.addHeader("X-Real-IP", "1.2.3.4");
        assertThat(resolver.resolve(direct)).isEqualTo("172.28.0.12");
    }
}
