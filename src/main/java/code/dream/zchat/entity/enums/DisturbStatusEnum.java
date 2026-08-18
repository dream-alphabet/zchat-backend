package code.dream.zchat.entity.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 消息免打扰状态枚举（好友和群聊通用）
 */
@Getter
@AllArgsConstructor
public enum DisturbStatusEnum {
    CLOSE(0, "开启提醒"),
    OPEN(1, "免打扰");

    private final Integer status;
    private final String desc;

    public static DisturbStatusEnum getByStatus(Integer status) {
        if (status == null) {
            return null;
        }
        for (DisturbStatusEnum disturbEnum : values()) {
            if (disturbEnum.getStatus().equals(status)) {
                return disturbEnum;
            }
        }
        return null;
    }
}
