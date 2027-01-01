package code.dream.zchat.entity.req.chat;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 搜索聊天记录请求参数
 */
@Data
public class SearchMsgReq {
    @NotBlank
    @Size(max = 100, message = "关键字不能超过100字")
    @Schema(description = "关键字")
    private String keyword;
    @NotBlank
    @Schema(description = "联系人id")
    private String contactId;
    @NotNull
    @Min(value = 1, message = "页码必须大于0")
    @Max(value = 10000, message = "页码不能超过10000")
    @Schema(description = "页码")
    private Integer page = 1;
    @NotNull
    @Min(value = 1, message = "每页条数必须大于0")
    @Max(value = 100, message = "每页条数最多100")
    @Schema(description = "每页条数")
    private Integer pageSize = 20;
}
