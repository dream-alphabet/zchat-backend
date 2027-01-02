package code.dream.zchat.entity.req.groupfile;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class RenameGroupFolderReq {
    @NotBlank(message = "文件夹名称不能为空")
    private String folderName;
}
