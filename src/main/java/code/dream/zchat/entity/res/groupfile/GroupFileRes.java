package code.dream.zchat.entity.res.groupfile;

import lombok.Data;

@Data
public class GroupFileRes {
    private Long id;
    private Long folderId;
    private String folderName;
    private Integer fileId;
    private String fileName;
    private Long fileSize;
    private Integer fileType;
    private String uploaderId;
    private String uploaderName;
    private Long createTime;
    private Long updateTime;
    private Boolean canManage;
}
