package code.dream.zchat.entity.req.group;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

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
}
