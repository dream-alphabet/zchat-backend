package code.dream.zchat.entity.req.contact;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 处理联系人申请请求参数
 */
@Data
public class HandleApplyReq {
    @NotNull
    @Schema(description = "联系人申请id")
    private Integer applyId;
    @NotNull
    @Schema(description = "处理状态")
    private Integer status;

    @Size(max = 20)
    @Schema(description = "处理备注（给申请人设置的备注，仅好友申请有效）", nullable = true)
    private String handleRemark;

    @Schema(description = "处理权限 0:允许看朋友圈 1:仅聊天（仅好友申请有效）", nullable = true)
    private Integer handlePermission;
}
