package code.dream.zchat.controller;

import code.dream.zchat.entity.po.User;
import code.dream.zchat.entity.req.user.LoginReq;
import code.dream.zchat.entity.req.user.RegisterReq;
import code.dream.zchat.entity.req.user.UpdateAvatarReq;
import code.dream.zchat.entity.res.common.Result;
import code.dream.zchat.entity.res.user.CaptchaRes;
import code.dream.zchat.entity.res.user.LoginRes;
import code.dream.zchat.exception.AppException;
import code.dream.zchat.interceptor.AllowPass;
import code.dream.zchat.service.IUserService;
import code.dream.zchat.utils.UserContextUtils;
import com.wf.captcha.ArithmeticCaptcha;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static code.dream.zchat.constants.Constants.CAPTCHA_EXPIRE_TIME;
import static code.dream.zchat.constants.Constants.CAPTCHA_KEY;

/**
 * 用户接口
 */
@Slf4j
@Tag(name = "用户接口")
@RestController
@RequestMapping("/user")
@RequiredArgsConstructor
@Validated
public class UserController {
    private final IUserService userService;
    private final StringRedisTemplate redisTemplate;

    @AllowPass
    @GetMapping("/captcha")
    @Operation(summary = "获取图形验证码")
    public Result<CaptchaRes> getCaptcha() {
        // 创建验证码，数字验证码
        ArithmeticCaptcha captcha = new ArithmeticCaptcha(100, 48);
        // 图形验证码结果
        String result = captcha.text();
        // 图形验证码(base64)
        String captchaBase64 = captcha.toBase64();
        // 图形验证码key
        String captchaKey = UUID.randomUUID().toString();
        // 存入redis
        redisTemplate.opsForValue().set(CAPTCHA_KEY + captchaKey, result, CAPTCHA_EXPIRE_TIME, TimeUnit.SECONDS);
        return Result.success(new CaptchaRes(captchaBase64, captchaKey));
    }

    @AllowPass
    @PostMapping("/register")
    @Operation(summary = "注册")
    public Result<String> register(@Valid @RequestBody RegisterReq registerReq) {
        verifyCaptcha(registerReq.getCaptchaKey(), registerReq.getUserCaptcha());
        userService.register(registerReq);
        return Result.success(null);
    }

    @AllowPass
    @PostMapping("/login")
    @Operation(summary = "登录")
    public Result<LoginRes> login(@Valid @RequestBody LoginReq loginReq) {
        verifyCaptcha(loginReq.getCaptchaKey(), loginReq.getUserCaptcha());
        LoginRes loginRes = userService.login(loginReq);
        return Result.success(loginRes);
    }

    @GetMapping("/userInfo")
    @Operation(summary = "获取当前用户信息")
    public Result<User> getUserInfo() {
        User user = UserContextUtils.getUser();
        return Result.success(user);
    }

    @PostMapping(value = "/updateAvatar", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "更新用户头像")
    public Result<String> updateAvatar(@Valid UpdateAvatarReq updateAvatarReq) {
        userService.updateAvatar(updateAvatarReq);
        return Result.success("success");
    }

    // 校验验证码
    private void verifyCaptcha(String captchaKey, String captchaValue) {
        String key = CAPTCHA_KEY + captchaKey;
        if (Boolean.FALSE.equals(redisTemplate.hasKey(key))) {
            throw new AppException("验证码已过期");
        }
        if (!captchaValue.equals(redisTemplate.opsForValue().get(key))) {
            throw new AppException("验证码错误");
        }
    }
}
