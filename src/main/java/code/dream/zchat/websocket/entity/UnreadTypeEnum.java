package code.dream.zchat.websocket.entity;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 未读类型枚举
 */
@Getter
@AllArgsConstructor
public enum UnreadTypeEnum {
    CONTACT_APPLY("联系人申请", "contactApply"),
    SHARE("朋友圈", "share");

    private final String desc;
    private final String type;
}
