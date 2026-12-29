package code.dream.zchat.entity.req.group;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class UpdateGroupReq {
    @Size(max = 50)
    @Schema(description = "新群聊名称", nullable = true)
    private String groupName;
    @Size(max = 500)
    @Schema(description = "新群公告", nullable = true)
    private String groupNotice;
}
