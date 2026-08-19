package code.dream.zchat.controller;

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
import code.dream.zchat.utils.UserContextUtils;
import com.wf.captcha.ArithmeticCaptcha;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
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
        redisUtils.setCaptcha(captchaKey, result);
        return Result.success(new CaptchaRes(captchaBase64, captchaKey));
    }

    @AllowPass
    @PostMapping("/register")
    @Operation(summary = "注册")
    public Result<String> register(@Valid @RequestBody RegisterReq registerReq) {
        verifyCaptcha(registerReq.getCaptchaKey(), registerReq.getUserCaptcha());
        userService.register(registerReq);
        return Result.success("success");
    }

    @AllowPass
    @PostMapping("/login")
    @Operation(summary = "登录")
    public Result<LoginRes> login(@Valid @RequestBody LoginReq loginReq) {
        verifyCaptcha(loginReq.getCaptchaKey(), loginReq.getUserCaptcha());
        LoginRes loginRes = userService.login(loginReq);
        return Result.success(loginRes);
    }

    @GetMapping("/logout")
    @Operation(summary = "退出登录")
    public Result<String> logout() {
        String userId = UserContextUtils.getUser().getUserId();
        // 删除登录信息
        redisUtils.removeUserToken(userId);
        return Result.success("success");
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

    @PostMapping("/updateInfo")
    @Operation(summary = "更新用户信息(性别/个性签名/添加类型)")
    public Result<User> updateInfo(@RequestBody UpdateUserInfoReq updateUserInfoReq) {
        User user = userService.updateInfo(updateUserInfoReq);
        return Result.success(user);
    }

    // 校验验证码
    private void verifyCaptcha(String captchaKey, String captchaValue) {
        String result = redisUtils.getCaptcha(captchaKey);
        if (StringTools.isEmpty(result)) {
            throw new AppException("验证码已过期");
        }
        if (!captchaValue.equals(result)) {
            throw new AppException("验证码错误");
        }
    }
}
