package code.dream.zchat.entity.res.contact;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

@Data
public class ContactApplyRes {
    @Schema(description = "申请id")
    private Integer applyId;
    @Schema(description = "申请人id")
    private String applyUserId;
    @Schema(description = "接收人id")
    private String receiveUserId;
    @Schema(description = "联系人类型 0:好友 1:群组")
    private Integer contactType;
    @Schema(description = "联系人或者群组id")
    private String contactId;
    @Schema(description = "联系人名称")
    private String contactName;
    @Schema(description = "群名称", nullable = true, requiredMode = Schema.RequiredMode.NOT_REQUIRED)
    private String groupName;
    @Schema(description = "状态 0:待处理 1:已同意  2:已拒绝")
    private Integer status;
    @Schema(description = "申请信息")
    private String applyInfo;
    @Schema(description = "申请备注", nullable = true)
    private String applyRemark;
    @Schema(description = "申请权限 0:允许看朋友圈 1:仅聊天", nullable = true)
    private Integer applyPermission;
    @Schema(description = "处理备注", nullable = true)
    private String handleRemark;
    @Schema(description = "处理权限 0:允许看朋友圈 1:仅聊天", nullable = true)
    private Integer handlePermission;
    @Schema(description = "申请时间")
    private Long applyTime;
    @Schema(description = "处理时间")
    private Long handleTime;
}
