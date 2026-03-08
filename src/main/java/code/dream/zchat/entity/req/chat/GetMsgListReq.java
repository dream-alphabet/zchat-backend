package code.dream.zchat.entity.req.chat;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 获取消息列表请求参数
 */
@Data
public class GetMsgListReq {
    @NotNull
    @Schema(description = "页码")
    private Integer page;
    @NotNull
    @Schema(description = "每页条数")
    private Integer pageSize;
    @NotBlank
    @Schema(description = "联系人id")
    public String contactId;
    @Schema(description = "最大消息id", requiredMode = Schema.RequiredMode.NOT_REQUIRED)
    public Long maxMessageId;
}
