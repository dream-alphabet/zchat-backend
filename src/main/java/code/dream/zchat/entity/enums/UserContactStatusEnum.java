package code.dream.zchat.entity.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 联系人状态枚举
 */
@Getter
@AllArgsConstructor
public enum UserContactStatusEnum {
    NOT_FRIEND(0, "非好友"),
    FRIEND(1, "好友"),
    DELETE(2, "已删除好友"),
    BE_DELETED(3, "被好友删除"),
    BLOCK(4, "已拉黑好友"),
    BE_BLOCKED(5, "被好友拉黑");

    private final Integer status;
    private final String desc;

    public static boolean isFriendOrBlocked(Integer status) {
        return FRIEND.status.equals(status) || BLOCK.status.equals(status) || BE_BLOCKED.status.equals(status);
    }
}
