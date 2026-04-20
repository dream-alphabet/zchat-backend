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
 * 聊天文件表
 * </p>
 *
 * @author dream
 * @since 2026-03-14
 */
@Data
@EqualsAndHashCode(callSuper = false)
@Accessors(chain = true)
@TableName("chat_file")
public class ChatFile implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 文件id
     */
    @TableId(value = "id", type = IdType.AUTO)
    private Integer id;

    /**
     * 文件大小, 单位字节
     */
    @TableField("file_size")
    private Long fileSize;

    /**
     * 文件类型, 0-图片, 1-视频, 2-文件
     */
    @TableField("file_type")
    private Integer fileType;

    /**
     * 文件哈希
     */
    @TableField("file_hash")
    private String fileHash;
}
