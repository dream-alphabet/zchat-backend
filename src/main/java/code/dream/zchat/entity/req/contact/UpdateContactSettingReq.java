package code.dream.zchat.entity.req.contact;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class UpdateContactSettingReq {
    @Schema(description = "联系人id")
    private String contactId;
    @Size(max = 20)
    @Schema(description = "备注", nullable = true)
    private String remark;
    @Size(max = 20)
    @Schema(description = "在群聊中的昵称", nullable = true)
    private String groupNickname;
    @Schema(description = "消息免打扰 0:关闭 1:开启", nullable = true)
    private Integer disturb;
    @Schema(description = "朋友圈权限 0:允许看朋友圈 1:仅聊天(仅好友有效)", nullable = true)
    private Integer permission;
    @Schema(description = "会话置顶 0:未置顶 1:置顶", nullable = true)
    private Integer isTop;
}
