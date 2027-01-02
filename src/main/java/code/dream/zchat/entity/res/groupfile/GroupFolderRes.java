package code.dream.zchat.entity.res.groupfile;

import lombok.Data;

@Data
public class GroupFolderRes {
    private Long id;
    private String folderName;
    private String creatorId;
    private String creatorName;
    private Long createTime;
    private Long updateTime;
    private Boolean canManage;
}
