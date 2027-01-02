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
import code.dream.zchat.interceptor.RateLimit;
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

import static code.dream.zchat.constants.Constants.TOKEN_HEADER;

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
    @RateLimit(action = "captcha", limit = 60, principal = RateLimit.Principal.CLIENT_IP)
    public Result<CaptchaRes> getCaptcha() {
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
    @RateLimit(action = "register", limit = 10, principal = RateLimit.Principal.CLIENT_IP)
    public Result<String> register(@Valid @RequestBody RegisterReq registerReq) {
        verifyCaptcha(registerReq.getCaptchaKey(), registerReq.getUserCaptcha());
        userService.register(registerReq);
        return Result.success("success");
    }

    @AllowPass
    @PostMapping("/login")
    @Operation(summary = "登录")
    @RateLimit(action = "login", limit = 20, principal = RateLimit.Principal.CLIENT_IP)
    public Result<LoginRes> login(@Valid @RequestBody LoginReq loginReq) {
        verifyCaptcha(loginReq.getCaptchaKey(), loginReq.getUserCaptcha());
        LoginRes loginRes = userService.login(loginReq);
        return Result.success(loginRes);
    }

    @GetMapping("/logout")
    @Operation(summary = "退出登录")
    @RateLimit(action = "user:logout", limit = 60)
    public Result<String> logout(HttpServletRequest request) {
        String userId = UserContextUtils.getUser().getUserId();
        // 只撤销本次请求携带的 token；旧设备迟到的退出请求不能删除或踢掉新登录
        String token = request.getHeader(TOKEN_HEADER);
        if (redisUtils.removeUserTokenIfMatches(userId, token)) {
            // 只清除本次 token 自己持有的并发登录短锁，不能删掉新登录正在使用的锁
            redisUtils.removeLoginLockIfValue(userId, token);
            // 撤销已建立的 WebSocket 连接，退出后不再接收推送
            channelContextUtils.logout(userId, token);
        }
        return Result.success("success");
    }

    @GetMapping("/userInfo")
    @Operation(summary = "获取当前用户信息")
    @RateLimit(action = "user:info", limit = 60)
    public Result<User> getUserInfo() {
        String userId = UserContextUtils.getUser().getUserId();
        // 从数据库读取最新资料，避免 Redis 会话快照在 updateInfo 后仍返回旧值
        return Result.success(userService.getById(userId));
    }

    @GetMapping("/turnCredentials")
    @Operation(summary = "获取 TURN 短期凭证")
    @RateLimit(action = "user:turn", limit = 60)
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
    @RateLimit(action = "user:avatar", limit = 10)
    public Result<String> updateAvatar(@Valid UpdateAvatarReq updateAvatarReq) {
        userService.updateAvatar(updateAvatarReq);
        return Result.success("success");
    }

    @PostMapping("/updateInfo")
    @Operation(summary = "更新用户信息(性别/个性签名/添加类型)")
    @RateLimit(action = "user:update", limit = 30)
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
