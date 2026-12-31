package code.dream.zchat.entity.req.chat;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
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
    @Size(max = 64 * 1024, message = "消息内容过大")
    @Schema(description = "消息内容")
    private String messageContent;
    @Schema(description = "文件，消息类型为文件时有值", requiredMode = Schema.RequiredMode.NOT_REQUIRED)
    private MultipartFile file;
    @Size(max = 1024 * 1024, message = "消息附加数据过大")
    @Schema(description = "消息附加数据, json格式", requiredMode = Schema.RequiredMode.NOT_REQUIRED)
    private String data;
    @Size(max = 64, message = "消息标识过长")
    @Schema(description = "客户端消息幂等ID，发送重试时复用", requiredMode = Schema.RequiredMode.NOT_REQUIRED)
    private String clientMsgId;
}
