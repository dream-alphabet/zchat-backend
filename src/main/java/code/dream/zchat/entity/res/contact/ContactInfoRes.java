package code.dream.zchat.entity.res.contact;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

@Data
public class ContactInfoRes {
    @Schema(description = "联系人id")
    private String contactId;
    @Schema(description = "联系人昵称")
    private String contactName;
    @Schema(description = "联系人状态")
    private Integer contactStatus;
    @Schema(description = "联系人类型")
    private Integer contactType;
    @Schema(description = "群聊人数", nullable = true)
    private Integer memberCount;
    @Schema(description = "群聊状态", nullable = true)
    private Integer groupStatus;
    @Schema(description = "会话id")
    private String sessionId;
    @Schema(description = "消息免打扰 0:关闭 1:开启(仅好友有效)", nullable = true)
    private Integer disturb;
    @Schema(description = "朋友圈权限 0:允许看朋友圈 1:仅聊天(仅好友有效)", nullable = true)
    private Integer permission;
    @Schema(description = "对方是否允许我看他的朋友圈(仅好友有效)", nullable = true)
    private Boolean canViewMoments;
    @Schema(description = "性别 0:女 1:男(仅好友有效)", nullable = true)
    private Integer gender;
    @Schema(description = "个性签名(仅好友有效)", nullable = true)
    private String personDesc;
}
