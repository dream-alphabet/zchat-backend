package code.dream.zchat.entity.req.contact;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 获取申请列表请求参数
 */
@Data
public class ApplyListReq {
    @NotNull
    @Min(value = 1, message = "页码必须大于0")
    @Max(value = 10000, message = "页码不能超过10000")
    @Schema(description = "页码")
    private Integer page;
    @NotNull
    @Min(value = 1, message = "每页条数必须大于0")
    @Max(value = 100, message = "每页条数最多100")
    @Schema(description = "每页条数")
    private Integer pageSize;
}
