package code.dream.zchat.entity.po;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.Accessors;

import java.io.Serial;
import java.io.Serializable;

/**
 * <p>
 * 动态多媒体资源
 * </p>
 *
 * @author dream
 * @since 2026-08-11
 */
@Data
@EqualsAndHashCode(callSuper = false)
@Accessors(chain = true)
@TableName("moments_media")
public class MomentsMedia implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    @TableId(value = "id", type = IdType.AUTO)
    private Integer id;

    /**
     * 关联的动态ID
     */
    @TableField("post_id")
    private Integer postId;

    /**
     * 发布者ID
     */
    @TableField("user_id")
    private String userId;

    /**
     * 1-图片, 2-视频
     */
    @TableField("media_type")
    private Integer mediaType;

    /**
     * 文件id
     */
    @TableField("file_id")
    private Integer fileId;

    /**
     * 文件名
     */
    @TableField("file_name")
    private String fileName;

    /**
     * 排序序号（0~8）
     */
    @TableField("sort_order")
    private Integer sortOrder;
}
