package code.dream.zchat.entity.po;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.experimental.Accessors;

@Data
@Accessors(chain = true)
@TableName("group_file")
public class GroupFile {
    @TableId(value = "id", type = IdType.AUTO)
    private Long id;
    @TableField("group_id")
    private String groupId;
    @TableField("folder_id")
    private Long folderId;
    @TableField("file_id")
    private Integer fileId;
    @TableField("file_name")
    private String fileName;
    @TableField("file_size")
    private Long fileSize;
    @TableField("file_type")
    private Integer fileType;
    @TableField("uploader_id")
    private String uploaderId;
    @TableField("uploader_name")
    private String uploaderName;
    @TableField("create_time")
    private Long createTime;
    @TableField("update_time")
    private Long updateTime;
}
