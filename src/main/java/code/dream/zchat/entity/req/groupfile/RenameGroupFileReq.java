package code.dream.zchat.entity.req.groupfile;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class RenameGroupFileReq {
    @NotBlank(message = "文件名不能为空")
    private String fileName;
}
