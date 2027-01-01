package code.dream.zchat.entity.po;

import lombok.Data;

/**
 * 聊天记录快照文件关系（message_id, file_id）
 */
@Data
public class ChatRecordFile {
    private Long messageId;
    private Integer fileId;
}
