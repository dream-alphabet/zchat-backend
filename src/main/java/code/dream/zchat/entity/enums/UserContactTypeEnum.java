package code.dream.zchat.entity.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.util.Objects;

/**
 * 联系人类型枚举
 */
@Getter
@AllArgsConstructor
public enum UserContactTypeEnum {
    USER(0, "U", "用户"), GROUP(1, "G", "群聊");

    // 类型值
    private final Integer type;
    // 前缀
    private final String prefix;
    // 描述
    private final String desc;

    public static UserContactTypeEnum getByPrefix(String contactId) {
        // 非空判断
        if (contactId == null || contactId.isEmpty()) {
            return null;
        }
        String prefix = contactId.substring(0, 1);
        for (UserContactTypeEnum e : UserContactTypeEnum.values()) {
            if (e.getPrefix().equals(prefix)) {
                return e;
            }
        }
        return null;
    }

    public static UserContactTypeEnum getByType(Integer contactType) {
        // 非空判断
        if (contactType == null) {
            return null;
        }
        for (UserContactTypeEnum e : UserContactTypeEnum.values()) {
            if (Objects.equals(e.getType(), contactType)) {
                return e;
            }
        }
        return null;
    }
}
