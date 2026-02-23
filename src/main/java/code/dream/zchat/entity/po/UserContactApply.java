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
 * 联系人申请
 * </p>
 *
 * @author dream
 * @since 2026-02-13
 */
@Data
@EqualsAndHashCode(callSuper = false)
@Accessors(chain = true)
@TableName("user_contact_apply")
public class UserContactApply implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 自增ID
     */
    @TableId(value = "apply_id", type = IdType.AUTO)
    private Integer applyId;

    /**
     * 申请人id
     */
    @TableField("apply_user_id")
    private String applyUserId;

    /**
     * 接收人id
     */
    @TableField("receive_user_id")
    private String receiveUserId;

    /**
     * 联系人类型 0:好友 1:群组
     */
    @TableField("contact_type")
    private Integer contactType;

    /**
     * 联系人或者群组id
     */
    @TableField("contact_id")
    private String contactId;

    /**
     * 状态 0:待处理 1:已同意  2:已拒绝
     */
    @TableField("status")
    private Integer status;

    /**
     * 申请信息
     */
    @TableField("apply_info")
    private String applyInfo;

    /**
     * 申请时间
     */
    @TableField("apply_time")
    private Long applyTime;

    /**
     * 处理时间
     */
    @TableField("handle_time")
    private Long handleTime;
}
