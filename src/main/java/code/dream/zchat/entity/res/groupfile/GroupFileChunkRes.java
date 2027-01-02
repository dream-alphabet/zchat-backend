package code.dream.zchat.entity.res.groupfile;

import lombok.Data;

@Data
public class GroupFileChunkRes {
    private Integer uploadedChunks;
    private Integer totalChunks;
}
