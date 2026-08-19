package code.dream.zchat.entity.po;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.Accessors;

import java.io.Serial;
import java.io.Serializable;

/**
 * <p>
 * 联系人
 * </p>
 *
 * @author dream
 * @since 2026-02-11
 */
@Data
@EqualsAndHashCode(callSuper = false)
@Accessors(chain = true)
@TableName("user_contact")
public class UserContact implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 用户ID
     */
    @TableField("user_id")
    private String userId;

    /**
     * 联系人ID或者群组ID
     */
    @TableField("contact_id")
    private String contactId;

    /**
     * 联系人类型 0:好友 1:群组
     */
    @TableField("contact_type")
    private Integer contactType;

    /**
     * 状态 0:非好友 1:好友 2:已删除好友 3:被好友删除 4:已拉黑好友 5:被好友拉黑
     */
    @TableField("status")
    private Integer status;

    /**
     * 备注，可以为空
     */
    @TableField("remark")
    private String remark;

    /**
     * 在群聊中的昵称，可以为空
     */
    @TableField("group_nickname")
    private String groupNickname;

    /**
     * 消息免打扰 0:关闭 1:开启
     */
    @TableField("disturb")
    private Integer disturb;

    /**
     * 朋友圈权限 0:允许看朋友圈 1:仅聊天(仅好友有效)
     */
    @TableField("permission")
    private Integer permission;

    /**
     * 会话置顶 0:未置顶 1:置顶
     */
    @TableField("is_top")
    private Integer isTop;

    /**
     * 创建时间
     */
    @TableField("create_time")
    private Long createTime;

    /**
     * 更新时间
     */
    @TableField("update_time")
    private Long updateTime;
}
