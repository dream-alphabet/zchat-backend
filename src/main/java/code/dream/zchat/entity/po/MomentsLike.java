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
 * 朋友圈点赞记录
 * </p>
 *
 * @author dream
 * @since 2026-08-12
 */
@Data
@EqualsAndHashCode(callSuper = false)
@Accessors(chain = true)
@TableName("moments_like")
public class MomentsLike implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 动态ID
     */
    @TableId(value = "post_id", type = IdType.INPUT)
    private Integer postId;

    /**
     * 点赞者ID
     */
    @TableField("user_id")
    private String userId;

    /**
     * 点赞时间
     */
    @TableField("create_time")
    private LocalDateTime createTime;
}
