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
    @Schema(description = "群聊人数", nullable = true, requiredMode = Schema.RequiredMode.NOT_REQUIRED)
    private Integer memberCount;
    @Schema(description = "会话id")
    private String sessionId;
}
