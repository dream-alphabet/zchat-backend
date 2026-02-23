package code.dream.zchat.entity.req.contact;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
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
    @Schema(description = "打招呼内容")
    private String applyInfo;
}
