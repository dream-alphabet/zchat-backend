package code.dream.zchat.entity.req;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 登录接口请求参数
 */
@Data
public class LoginReq {
    @NotBlank
    @Email
    @Schema(description = "邮箱")
    private String email;
    @NotBlank
    @Size(min = 8, max = 20)
    @Schema(description = "密码")
    private String password;
}
