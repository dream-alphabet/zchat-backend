package code.dream.zchat.entity.req.contact;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 发送添加朋友申请请求参数
 */
@Data
public class SendApplyReq {
    @NotBlank
    @Schema(description = "联系人id")
    private String contactId;

    @NotBlank
    @Size(max = 100)
    @Schema(description = "打招呼内容")
    private String applyInfo;

    @Size(max = 20)
    @Schema(description = "申请备注（给接收人设置的备注，仅好友申请有效）", nullable = true)
    private String applyRemark;

    @Schema(description = "申请权限 0:允许看朋友圈 1:仅聊天（仅好友申请有效）", nullable = true)
    private Integer applyPermission;
}
