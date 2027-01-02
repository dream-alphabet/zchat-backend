package code.dream.zchat.entity.po;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.experimental.Accessors;

@Data
@Accessors(chain = true)
@TableName("group_file_upload")
public class GroupFileUpload {
    @TableId(value = "upload_id", type = IdType.INPUT)
    private String uploadId;
    @TableField("group_id")
    private String groupId;
    @TableField("folder_id")
    private Long folderId;
    @TableField("user_id")
    private String userId;
    @TableField("file_name")
    private String fileName;
    @TableField("file_size")
    private Long fileSize;
    @TableField("file_type")
    private Integer fileType;
    @TableField("chunk_size")
    private Integer chunkSize;
    @TableField("total_chunks")
    private Integer totalChunks;
    @TableField("uploaded_chunks")
    private Integer uploadedChunks;
    @TableField("fingerprint")
    private String fingerprint;
    @TableField("status")
    private Integer status;
    @TableField("result_file_id")
    private Long resultFileId;
    @TableField("create_time")
    private Long createTime;
    @TableField("update_time")
    private Long updateTime;
    @TableField("expire_time")
    private Long expireTime;
}
