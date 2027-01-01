package code.dream.zchat.controller;

import code.dream.zchat.config.AppConfigProperties;
import code.dream.zchat.entity.po.User;
import code.dream.zchat.entity.req.user.LoginReq;
import code.dream.zchat.entity.req.user.RegisterReq;
import code.dream.zchat.entity.req.user.UpdateAvatarReq;
import code.dream.zchat.entity.req.user.UpdateUserInfoReq;
import code.dream.zchat.entity.res.common.Result;
import code.dream.zchat.entity.res.user.CaptchaRes;
import code.dream.zchat.entity.res.user.LoginRes;
import code.dream.zchat.exception.AppException;
import code.dream.zchat.interceptor.AllowPass;
import code.dream.zchat.service.IUserService;
import code.dream.zchat.utils.RedisUtils;
import code.dream.zchat.utils.StringTools;
import code.dream.zchat.utils.TurnCredentialUtils;
import code.dream.zchat.utils.UserContextUtils;
import code.dream.zchat.websocket.utils.ChannelContextUtils;
import com.wf.captcha.SpecCaptcha;
import com.wf.captcha.base.Captcha;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

/**
 * 用户接口
 */
@Tag(name = "用户接口")
@RestController
@RequestMapping("/user")
@RequiredArgsConstructor
@Validated
public class UserController {
    private final IUserService userService;
    private final RedisUtils redisUtils;
    private final ChannelContextUtils channelContextUtils;
    private final AppConfigProperties appConfigProperties;

    @AllowPass
    @GetMapping("/captcha")
    @Operation(summary = "获取图形验证码")
    public Result<CaptchaRes> getCaptcha(HttpServletRequest request) {
        checkRateLimit("captcha", getClientIp(request), 60);
        // 4 位纯数字字符验证码：不依赖 JDK 21 已移除的 Nashorn 脚本引擎
        SpecCaptcha captcha = new SpecCaptcha(100, 48, 4);
        captcha.setCharType(Captcha.TYPE_ONLY_NUMBER);
        // 图形验证码结果
        String result = captcha.text();
        // 图形验证码(base64)
        String captchaBase64 = captcha.toBase64();
        // 图形验证码key
        String captchaKey = UUID.randomUUID().toString();
        // 存入redis
        redisUtils.setCaptcha(captchaKey, result);
        return Result.success(new CaptchaRes(captchaBase64, captchaKey));
    }

    @AllowPass
    @PostMapping("/register")
    @Operation(summary = "注册")
    public Result<String> register(@Valid @RequestBody RegisterReq registerReq, HttpServletRequest request) {
        checkRateLimit("register", getClientIp(request), 10);
        verifyCaptcha(registerReq.getCaptchaKey(), registerReq.getUserCaptcha());
        userService.register(registerReq);
        return Result.success("success");
    }

    @AllowPass
    @PostMapping("/login")
    @Operation(summary = "登录")
    public Result<LoginRes> login(@Valid @RequestBody LoginReq loginReq, HttpServletRequest request) {
        checkRateLimit("login", getClientIp(request), 20);
        verifyCaptcha(loginReq.getCaptchaKey(), loginReq.getUserCaptcha());
        LoginRes loginRes = userService.login(loginReq);
        return Result.success(loginRes);
    }

    // 取真实客户端 IP：仅信任回环或配置的代理地址转发来的头，防止直连伪造
    private String getClientIp(HttpServletRequest request) {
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

    // 回环始终可信；其余只匹配配置的具体代理地址（不再信任整个 172.16/12 网段）
    static boolean matchesTrustedProxy(String ip, java.util.List<String> trustedProxies) {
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

    // 按 IP 限流，防止暴力登录/批量注册
    private void checkRateLimit(String action, String ip, int limit) {
        if (!redisUtils.tryInc("rate:" + action + ":" + ip, limit, 60)) {
            throw new AppException("操作过于频繁，请稍后再试");
        }
    }

    @GetMapping("/logout")
    @Operation(summary = "退出登录")
    public Result<String> logout() {
        String userId = UserContextUtils.getUser().getUserId();
        // 删除登录信息
        redisUtils.removeUserToken(userId);
        // 清除并发登录短锁，允许立即重新登录
        redisUtils.removeLoginLock(userId);
        // 撤销已建立的 WebSocket 连接，退出后不再接收推送
        channelContextUtils.logout(userId);
        return Result.success("success");
    }

    @GetMapping("/userInfo")
    @Operation(summary = "获取当前用户信息")
    public Result<User> getUserInfo() {
        String userId = UserContextUtils.getUser().getUserId();
        // 从数据库读取最新资料，避免 Redis 会话快照在 updateInfo 后仍返回旧值
        return Result.success(userService.getById(userId));
    }

    @GetMapping("/turnCredentials")
    @Operation(summary = "获取 TURN 短期凭证")
    public Result<java.util.Map<String, Object>> getTurnCredentials() {
        String secret = appConfigProperties.getTurnSecret();
        if (StringTools.isEmpty(secret)) {
            throw new AppException("通话服务未配置");
        }
        String userId = UserContextUtils.getUser().getUserId();
        long expire = System.currentTimeMillis() / 1000 + 300;
        return Result.success(TurnCredentialUtils.build(secret, userId, expire));
    }

    @PostMapping(value = "/updateAvatar", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "更新用户头像")
    public Result<String> updateAvatar(@Valid UpdateAvatarReq updateAvatarReq) {
        String userId = UserContextUtils.getUser().getUserId();
        if (!redisUtils.tryInc("rate:user:avatar:" + userId, 10, 60)) {
            throw new AppException("操作过于频繁，请稍后再试");
        }
        userService.updateAvatar(updateAvatarReq);
        return Result.success("success");
    }

    @PostMapping("/updateInfo")
    @Operation(summary = "更新用户信息(性别/个性签名/添加类型)")
    public Result<User> updateInfo(@RequestBody UpdateUserInfoReq updateUserInfoReq) {
        User user = userService.updateInfo(updateUserInfoReq);
        return Result.success(user);
    }

    // 校验验证码（一次性消费，防止重复使用）
    private void verifyCaptcha(String captchaKey, String captchaValue) {
        String result = redisUtils.consumeCaptcha(captchaKey);
        if (StringTools.isEmpty(result)) {
            throw new AppException("验证码已过期");
        }
        if (!captchaValue.equals(result)) {
            throw new AppException("验证码错误");
        }
    }
}
