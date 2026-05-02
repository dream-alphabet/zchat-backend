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
 * 群组表
 * </p>
 *
 * @author dream
 * @since 2026-02-11
 */
@Data
@EqualsAndHashCode(callSuper = false)
@Accessors(chain = true)
@TableName("group_info")
public class Group implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 群ID
     */
    @TableId(value = "group_id", type = IdType.AUTO)
    private String groupId;

    /**
     * 群组名
     */
    @TableField("group_name")
    private String groupName;

    /**
     * 群主id
     */
    @TableField("group_owner_id")
    private String groupOwnerId;

    /**
     * 群公告
     */
    @TableField("group_notice")
    private String groupNotice;

    /**
     * 0:直接加入 1:管理员同意后加入
     */
    @TableField("join_type")
    private Integer joinType;

    /**
     * 状态 0:正常 1:解散
     */
    @TableField("status")
    private Integer status;

    /**
     * 创建时间
     */
    @TableField("create_time")
    private Long createTime;
}
