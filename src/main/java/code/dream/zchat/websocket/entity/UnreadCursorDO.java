package code.dream.zchat.websocket.entity;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class UnreadCursorDO {
    private String sessionId;
    private Long lastMessageId;
}
