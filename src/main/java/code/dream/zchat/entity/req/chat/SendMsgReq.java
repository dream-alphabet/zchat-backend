package code.dream.zchat.entity.req.chat;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import org.springframework.web.multipart.MultipartFile;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.NOT_REQUIRED;

@Data
public class SendMsgReq {
    @Schema(description = "联系人id")
    private String contactId;
    @Schema(description = "联系人类型")
    private Integer contactType;
    @Schema(description = "消息类型")
    private Integer messageType;
    @Schema(description = "消息内容")
    private String messageContent;
    @Schema(description = "文件，消息类型为文件时有值", requiredMode = NOT_REQUIRED)
    private MultipartFile file;
}
