package code.dream.zchat.entity.res.user;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Data;

@Data
@AllArgsConstructor
public class CaptchaRes {
    @Schema(description = "图形验证码(base64)")
    private String captcha;
    @Schema(description = "验证码key")
    private String captchaKey;
}
