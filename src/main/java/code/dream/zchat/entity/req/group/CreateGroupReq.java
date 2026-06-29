package code.dream.zchat.entity.req.group;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import org.springframework.web.multipart.MultipartFile;

/**
 * 创建群聊请求参数
 */
@Data
public class CreateGroupReq {
    @NotBlank
    @Schema(description = "群名称")
    private String groupName;
    @Schema(description = "群公告", requiredMode = Schema.RequiredMode.NOT_REQUIRED)
    private String groupNotice;
    @Schema(description = "群封面", requiredMode = Schema.RequiredMode.NOT_REQUIRED)
    private MultipartFile cover;
}
