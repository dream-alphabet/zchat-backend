package code.dream.zchat.entity.req.chat;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

@Data
@Schema(description = "转发消息请求参数")
public class ShareMsgReq {
    @Schema(description = "要转发的消息id")
    private Long messageId;
    @Schema(description = "新接收方id")
    private String contactId;
    @Schema(description = "新接受方联系人类型")
    private Integer contactType;
}
