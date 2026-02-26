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
 * 会话表
 * </p>
 *
 * @author dream
 * @since 2026-02-25
 */
@Data
@EqualsAndHashCode(callSuper = false)
@Accessors(chain = true)
@TableName("chat_session")
public class ChatSession implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 会话ID
     */
    @TableId(value = "session_id", type = IdType.AUTO)
    private String sessionId;

    /**
     * 最后接受的消息
     */
    @TableField("last_message")
    private String lastMessage;

    /**
     * 最后接受消息时间(时间戳毫秒)
     */
    @TableField("last_receive_time")
    private Long lastReceiveTime;
}
