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
 * 消息收藏表（保存收藏时的消息快照）
 * </p>
 */
@Data
@EqualsAndHashCode(callSuper = false)
@Accessors(chain = true)
@TableName("chat_favorite")
public class ChatFavorite implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    @TableField("user_id")
    private String userId;

    @TableField("message_id")
    private Long messageId;

    @TableField("message_type")
    private Integer messageType;

    @TableField("message_content")
    private String messageContent;

    @TableField("send_user_id")
    private String sendUserId;

    @TableField("send_user_nickname")
    private String sendUserNickname;

    @TableField("send_time")
    private Long sendTime;

    @TableField("contact_id")
    private String contactId;

    @TableField("contact_type")
    private Integer contactType;

    @TableField("file_id")
    private Integer fileId;

    @TableField("file_name")
    private String fileName;

    @TableField("file_type")
    private Integer fileType;

    @TableField("file_size")
    private Long fileSize;

    @TableField("data")
    private String data;

    @TableField("create_time")
    private Long createTime;
}
