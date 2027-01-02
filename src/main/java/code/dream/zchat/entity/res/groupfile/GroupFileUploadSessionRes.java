package code.dream.zchat.entity.res.groupfile;

import lombok.Data;

@Data
public class GroupFileUploadSessionRes {
    private String uploadId;
    private Integer chunkSize;
    private Integer totalChunks;
    private Integer uploadedChunks;
    private Long expireTime;
}
