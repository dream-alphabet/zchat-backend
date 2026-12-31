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
 * 聊天消息表
 * </p>
 *
 * @author dream
 * @since 2026-03-02
 */
@Data
@EqualsAndHashCode(callSuper = false)
@Accessors(chain = true)
@TableName("chat_message")
public class ChatMessage implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 消息自增ID
     */
    @TableId(value = "message_id", type = IdType.AUTO)
    private Long messageId;

    /**
     * 会话ID
     */
    @TableField("session_id")
    private String sessionId;

    /**
     * 消息类型
     */
    @TableField("message_type")
    private Integer messageType;

    /**
     * 消息内容
     */
    @TableField("message_content")
    private String messageContent;

    /**
     * 发送人ID, 如果消息类型为群聊通知时为空
     */
    @TableField("send_user_id")
    private String sendUserId;

    /**
     * 发送时间
     */
    @TableField("send_time")
    private Long sendTime;

    /**
     * 接收联系人ID
     */
    @TableField("contact_id")
    private String contactId;

    /**
     * 联系人类型 0:单聊 1:群聊
     */
    @TableField("contact_type")
    private Integer contactType;

    /**
     * 文件id, 消息类型为文件时有值
     */
    @TableField("file_id")
    private Integer fileId;

    /**
     * 文件名
     */
    @TableField("file_name")
    private String fileName;

    /**
     * 文件类型, 消息类型为文件时有值
     */
    @TableField("file_type")
    private Integer fileType;

    /**
     * 文件大小
     */
    @TableField("file_size")
    private Long fileSize;

    /**
     * 状态 0:正在发送 1:已发送
     */
    @TableField("status")
    private Integer status;

    /**
     * 消息附加数据，某些消息类型可能有附加数据，json格式
     */
    @TableField("data")
    private String data;

    /**
     * 客户端消息幂等ID，仅用于发送重试去重
     */
    @TableField("client_msg_id")
    private String clientMsgId;
}
