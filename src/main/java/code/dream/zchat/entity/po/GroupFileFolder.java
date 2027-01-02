package code.dream.zchat.entity.po;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.experimental.Accessors;

@Data
@Accessors(chain = true)
@TableName("group_file_folder")
public class GroupFileFolder {
    @TableId(value = "id", type = IdType.AUTO)
    private Long id;
    @TableField("group_id")
    private String groupId;
    @TableField("folder_name")
    private String folderName;
    @TableField("creator_id")
    private String creatorId;
    @TableField("creator_name")
    private String creatorName;
    @TableField("create_time")
    private Long createTime;
    @TableField("update_time")
    private Long updateTime;
}
