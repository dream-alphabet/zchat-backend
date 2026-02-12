package code.dream.zchat.entity.res.user;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 登录接口响应结果
 */
@Data
public class LoginRes {
    @Schema(description = "token登录凭证")
    private String token;
}
