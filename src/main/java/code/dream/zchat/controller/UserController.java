package code.dream.zchat.controller;

import code.dream.zchat.entity.req.LoginReq;
import code.dream.zchat.entity.req.RegisterReq;
import code.dream.zchat.entity.res.LoginRes;
import code.dream.zchat.entity.res.Result;
import code.dream.zchat.service.IUserService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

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

    @PostMapping("/register")
    @Operation(summary = "注册")
    public Result<String> register(@Valid @RequestBody RegisterReq registerReq) {
        userService.register(registerReq);
        return Result.success(null);
    }

    @PostMapping("/login")
    @Operation(summary = "登录")
    public Result<LoginRes> login(@Valid @RequestBody LoginReq loginReq) {
        LoginRes loginRes = userService.login(loginReq);
        return Result.success(loginRes);
    }
}
