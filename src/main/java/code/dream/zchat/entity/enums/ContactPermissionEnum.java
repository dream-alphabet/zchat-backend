package code.dream.zchat.entity.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 好友朋友圈权限枚举（仅私聊有效）
 */
@Getter
@AllArgsConstructor
public enum ContactPermissionEnum {
    ALLOW_MOMENTS(0, "允许看朋友圈"),
    ONLY_CHAT(1, "仅聊天");

    private final Integer permission;
    private final String desc;

    public static ContactPermissionEnum getByPermission(Integer permission) {
        if (permission == null) {
            return null;
        }
        for (ContactPermissionEnum permissionEnum : values()) {
            if (permissionEnum.getPermission().equals(permission)) {
                return permissionEnum;
            }
        }
        return null;
    }
}
