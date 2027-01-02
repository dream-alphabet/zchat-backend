package code.dream.zchat.entity.res.groupfile;

import code.dream.zchat.entity.res.common.PageRes;
import lombok.Data;

import java.util.List;

@Data
public class GroupFileListRes {
    private Long quotaBytes;
    private Long usedBytes;
    private List<GroupFolderRes> folders;
    private PageRes<GroupFileRes> files;
}
