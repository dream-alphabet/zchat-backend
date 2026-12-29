package code.dream.zchat.entity.po;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.Accessors;

import java.io.Serial;
import java.io.Serializable;

/**
 * <p>
 * 用户表
 * </p>
 *
 * @author dream
 * @since 2026-01-06
 */
@Data
@EqualsAndHashCode(callSuper = false)
@Accessors(chain = true)
@TableName("user")
public class User implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 用户id
     */
    @TableId(value = "user_id", type = IdType.AUTO)
    private String userId;

    /**
     * 邮箱
     */
    @TableField("email")
    private String email;

    /**
     * 用户昵称，最长12个字
     */
    @TableField("nickname")
    private String nickname;

    /**
     * 密码
     */
    @TableField("password")
    @JsonIgnore
    private String password;

    /**
     * 添加类型，0: 不需要同意直接加 1: 需要验证
     */
    @TableField("join_type")
    private Integer joinType;

    /**
     * 性别，0: 女 1: 男
     */
    @TableField("gender")
    private Integer gender;

    /**
     * 个性签名，最长200字
     */
    @TableField("person_desc")
    private String personDesc;

    /**
     * 创建时间(注册时间)
     */
    @TableField("create_time")
    private Long createTime;

    /**
     * 最后一次登录时间
     */
    @TableField("last_login_time")
    private Long lastLoginTime;

    /**
     * 最后一次下线时间
     */
    @TableField("last_off_time")
    private Long lastOffTime;
}
