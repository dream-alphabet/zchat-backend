package code.dream.zchat.websocket.entity;

import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
public class UnreadCountDO {
    private String sessionId;
    private Integer unreadCount;
    // 本次统计到的最新消息/申请 id，客户端用它推进游标，避免重连重复计数
    private Long lastMessageId;
    // 未读消息里是否有 @ 当前用户或 @所有人 的群消息，用于会话列表“有人@我”标记
    private Boolean atMe;

    public UnreadCountDO(String sessionId, Integer unreadCount) {
        this.sessionId = sessionId;
        this.unreadCount = unreadCount;
    }
}
