package code.dream.zchat.websocket.entity;

import lombok.AllArgsConstructor;
import lombok.Data;

@Data
@AllArgsConstructor
public class ServerMsg {
    // 消息类型
    private String type;
    // 消息本体
    private Object msg;
}
