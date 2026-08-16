package code.dream.zchat.entity.req.chat;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 搜索聊天记录请求参数
 */
@Data
public class SearchMsgReq {
    @NotBlank
    @Schema(description = "关键字")
    private String keyword;
    @NotBlank
    @Schema(description = "联系人id")
    private String contactId;
    @NotNull
    @Schema(description = "页码")
    private Integer page = 1;
    @NotNull
    @Schema(description = "每页条数")
    private Integer pageSize = 20;
}
