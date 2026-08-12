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
import java.time.LocalDateTime;

/**
 * <p>
 * 评论表
 * </p>
 *
 * @author dream
 * @since 2026-08-12
 */
@Data
@EqualsAndHashCode(callSuper = false)
@Accessors(chain = true)
@TableName("moments_comment")
public class MomentsComment implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    @TableId(value = "id", type = IdType.AUTO)
    private Integer id;

    /**
     * 动态ID
     */
    @TableField("post_id")
    private Integer postId;

    /**
     * 评论者ID
     */
    @TableField("user_id")
    private String userId;

    /**
     * 父评论ID(null表示一级评论，非空表示非一级评论)
     */
    @TableField("parent_id")
    private Integer parentId;

    /**
     * 回复给哪个用户ID（冗余，便于前端展示@）
     */
    @TableField("reply_to_user_id")
    private String replyToUserId;

    /**
     * 评论内容
     */
    @TableField("content")
    private String content;

    /**
     * 0-正常, -1-删除
     */
    @TableField("status")
    private Integer status;

    /**
     * 发布时间
     */
    @TableField("create_time")
    private LocalDateTime createTime;
}
