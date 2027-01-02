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
    CONTACT_APPLY("联系人申请", "contactApply"),
    ADD_CONTACT("新增联系人/群聊", "addContact"),
    RECALL_MESSAGE("撤回消息", "recallMessage"),
    DISSOLVE_GROUP("群聊已解散", "dissolveGroup"),
    UPDATE_GROUP("修改群聊信息", "updateGroup"),
    DELETE_CONTACT("删除联系人/退出群聊", "deleteContact"),
    AI_TYPING("机器人输入中", "aiTyping"),
    PROFILE_UPDATE("头像或朋友圈背景更新", "profileUpdate"),
    CONTACT_STATUS_UPDATE("联系人状态更新", "contactStatusUpdate"),
    MOMENTS_INTERACTION("朋友圈互动", "momentsInteraction");

    private final String desc;
    private final String type;
}
