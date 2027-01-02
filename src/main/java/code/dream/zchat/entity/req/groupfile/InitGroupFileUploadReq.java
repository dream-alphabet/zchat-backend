package code.dream.zchat.entity.req.groupfile;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class InitGroupFileUploadReq {
    @NotBlank(message = "群聊id不能为空")
    private String groupId;
    private Long folderId;
    @NotBlank(message = "文件名不能为空")
    private String fileName;
    @NotNull(message = "文件不能为空")
    @Min(value = 1, message = "文件不能为空")
    private Long fileSize;
    @NotBlank(message = "文件指纹不能为空")
    @Size(max = 255, message = "文件指纹过长")
    private String fingerprint;
}
