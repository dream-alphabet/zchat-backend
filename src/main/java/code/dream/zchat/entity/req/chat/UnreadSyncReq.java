package code.dream.zchat.entity.req.chat;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.Map;

@Data
public class UnreadSyncReq {
    // sessionId -> 客户端已计入未读或已读的最大消息 id
    @Size(max = 1000)
    private Map<String, Long> cursors;

    // 客户端已看到或已计入未读的最大好友申请 id
    @Min(0)
    private Long lastApplyId;
}
