package code.dream.zchat.entity.req.groupfile;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class CompleteGroupFileUploadReq {
    @NotBlank(message = "上传会话不能为空")
    private String uploadId;
}
