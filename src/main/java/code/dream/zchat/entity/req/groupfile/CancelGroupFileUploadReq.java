package code.dream.zchat.entity.req.groupfile;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class CancelGroupFileUploadReq {
    @NotBlank(message = "上传会话不能为空")
    private String uploadId;
}
