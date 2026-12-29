package code.dream.zchat.entity.req.user;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import org.springframework.web.multipart.MultipartFile;

@Data
public class UpdateAvatarReq {
    @NotNull(message = "头像不能为空")
    @Schema(description = "新头像")
    private MultipartFile avatar;
}
