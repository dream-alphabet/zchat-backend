package code.dream.zchat.websocket.entity;

import code.dream.zchat.entity.res.chat.ChatSessionRes;
import code.dream.zchat.entity.res.contact.UserContactRes;
import lombok.AllArgsConstructor;
import lombok.Data;

@Data
@AllArgsConstructor
public class AddContactMsg {
    private Integer contactType;
    private UserContactRes contact;
    private ChatSessionRes session;
}
