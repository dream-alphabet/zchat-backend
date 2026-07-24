package code.dream.zchat.entity.req.group;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

@Data
public class UpdateGroupReq {
    @Schema(description = "新群聊名称", nullable = true)
    private String groupName;
    @Schema(description = "新群公告", nullable = true)
    private String groupNotice;
}
