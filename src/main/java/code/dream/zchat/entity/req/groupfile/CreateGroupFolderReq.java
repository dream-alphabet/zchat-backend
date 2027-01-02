package code.dream.zchat.entity.req.groupfile;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class CreateGroupFolderReq {
    @NotBlank(message = "群聊id不能为空")
    private String groupId;
    @NotBlank(message = "文件夹名称不能为空")
    private String folderName;
}
