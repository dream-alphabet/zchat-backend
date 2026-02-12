package code.dream.zchat.entity.req.user;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 注册接口请求参数
 */
@Data
public class RegisterReq {
    @NotBlank
    @Size(min = 5, max = 12)
    @Schema(description = "用户昵称")
    private String nickname;
    @NotBlank
    @Email
    @Schema(description = "邮箱")
    private String email;
    @NotBlank
    @Size(min = 8, max = 20)
    @Schema(description = "密码")
    private String password;
    @NotBlank
    @Schema(description = "验证码key")
    private String captchaKey;
    @NotBlank
    @Schema(description = "用户填写的验证码")
    private String userCaptcha;
}
