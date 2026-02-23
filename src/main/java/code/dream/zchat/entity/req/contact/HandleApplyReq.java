package code.dream.zchat.entity.req.contact;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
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
}
