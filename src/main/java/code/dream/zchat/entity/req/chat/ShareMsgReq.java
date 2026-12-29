package code.dream.zchat.entity.req.chat;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Data
@Schema(description = "转发消息请求参数")
public class ShareMsgReq {
    @NotNull
    @Schema(description = "要转发的消息id")
    private Long messageId;
    @NotBlank
    @Schema(description = "新接收方id")
    private String contactId;
    @NotNull
    @Schema(description = "新接受方联系人类型")
    private Integer contactType;
}
