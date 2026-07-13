package code.dream.zchat.entity.res.contact;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

@Data
public class UserContactRes {
    @Schema(description = "联系人id")
    private String contactId;
    @Schema(description = "联系人类型")
    private Integer contactType;
    @Schema(description = "联系人昵称")
    private String contactName;
}
