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
 * 朋友圈动态表
 * </p>
 *
 * @author dream
 * @since 2026-08-11
 */
@Data
@EqualsAndHashCode(callSuper = false)
@Accessors(chain = true)
@TableName("moments_post")
public class MomentsPost implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 动态ID，全局唯一
     */
    @TableId(value = "id", type = IdType.AUTO)
    private Integer id;

    /**
     * 发布者用户ID（分片键）
     */
    @TableField("user_id")
    private String userId;

    /**
     * 文字内容（纯文本，不含富文本）
     */
    @TableField("content")
    private String content;

    /**
     * 可见类型: 0-公开, 1-私密(仅自己), 2-部分可见, 3-不给谁看
     */
    @TableField("visible_type")
    private Integer visibleType;

    /**
     * 当visible_type=2或3时，存储具体user_id列表（JSON数组）
     */
    @TableField("visible_users")
    private String visibleUsers;

    /**
     * 状态: 0-正常, -1-已删除(软删)
     */
    @TableField("status")
    private Integer status;

    /**
     * 创建时间(发布时间)
     */
    @TableField("create_time")
    private LocalDateTime createTime;
}
