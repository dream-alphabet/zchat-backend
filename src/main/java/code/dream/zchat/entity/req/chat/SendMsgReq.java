package code.dream.zchat.entity.req.chat;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import org.springframework.web.multipart.MultipartFile;

@Data
public class SendMsgReq {
    @NotNull
    @Schema(description = "联系人id")
    private String contactId;
    @NotNull
    @Schema(description = "联系人类型")
    private Integer contactType;
    @NotNull
    @Schema(description = "消息类型")
    private Integer messageType;
    @NotNull
    @Schema(description = "消息内容")
    private String messageContent;
    @Schema(description = "文件，消息类型为文件时有值", requiredMode = Schema.RequiredMode.NOT_REQUIRED)
    private MultipartFile file;
    @Schema(description = "消息附加数据, json格式", requiredMode = Schema.RequiredMode.NOT_REQUIRED)
    private String data;
}
