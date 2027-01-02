package code.dream.zchat.entity.po;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.experimental.Accessors;

import java.io.Serial;
import java.io.Serializable;

/**
 * 群管理员
 */
@Data
@Accessors(chain = true)
@TableName("group_admin")
public class GroupAdmin implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    @TableField("group_id")
    private String groupId;

    @TableField("user_id")
    private String userId;

    @TableField("create_time")
    private Long createTime;
}
