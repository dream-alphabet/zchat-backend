package code.dream.zchat.websocket.entity;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 服务器消息类型
 */
@Getter
@AllArgsConstructor
public enum ServerMsgTypeEnum {
    CHAT("聊天消息", "chat"),
    CONTACT_APPLY("联系人申请", "contactApply");

    private final String desc;
    private final String type;
}
