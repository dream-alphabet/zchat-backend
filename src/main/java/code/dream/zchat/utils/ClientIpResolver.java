package code.dream.zchat.utils;

import code.dream.zchat.config.AppConfigProperties;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 取真实客户端 IP：仅信任回环或配置的代理地址转发来的头，防止直连伪造。
 */
@Component
@RequiredArgsConstructor
public class ClientIpResolver {
    private final AppConfigProperties appConfigProperties;

    public String resolve(HttpServletRequest request) {
        String remote = request.getRemoteAddr();
        if (matchesTrustedProxy(remote, appConfigProperties.getTrustedProxies())) {
            String realIp = request.getHeader("X-Real-IP");
            if (!StringTools.isEmpty(realIp)) {
                return realIp;
            }
            String forwarded = request.getHeader("X-Forwarded-For");
            if (!StringTools.isEmpty(forwarded)) {
                return forwarded.split(",")[0].trim();
            }
        }
        return remote;
    }

    public static boolean matchesTrustedProxy(String ip, List<String> trustedProxies) {
        try {
            java.net.InetAddress addr = java.net.InetAddress.getByName(ip);
            if (addr.isLoopbackAddress()) {
                return true;
            }
            if (trustedProxies == null) {
                return false;
            }
            for (String trusted : trustedProxies) {
                if (StringTools.isEmpty(trusted)) {
                    continue;
                }
                try {
                    if (java.net.InetAddress.getByName(trusted.trim()).equals(addr)) {
                        return true;
                    }
                } catch (Exception ignored) {
                    // 忽略非法配置项
                }
            }
            return false;
        } catch (Exception e) {
            return false;
        }
    }
}
