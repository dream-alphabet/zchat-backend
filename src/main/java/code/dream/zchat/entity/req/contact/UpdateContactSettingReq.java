package code.dream.zchat.entity.req.contact;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

@Data
public class UpdateContactSettingReq {
    @Schema(description = "联系人id")
    private String contactId;
    @Schema(description = "备注", nullable = true)
    private String remark;
}
