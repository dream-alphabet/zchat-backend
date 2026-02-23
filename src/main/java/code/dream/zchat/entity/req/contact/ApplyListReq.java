package code.dream.zchat.entity.req.contact;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 获取申请列表请求参数
 */
@Data
public class ApplyListReq {
    @NotNull
    @Schema(description = "页码")
    private Integer page;
    @NotNull
    @Schema(description = "每页条数")
    private Integer pageSize;
    @NotNull
    @Schema(description = "联系人类型")
    Integer contactType;
}
