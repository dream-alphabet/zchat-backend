package code.dream.zchat.entity.req.user;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import org.springframework.web.multipart.MultipartFile;

@Data
public class UpdateAvatarReq {
    @Schema(description = "新头像")
    private MultipartFile avatar;
}
