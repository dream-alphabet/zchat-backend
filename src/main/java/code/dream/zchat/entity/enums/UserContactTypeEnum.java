package code.dream.zchat.entity.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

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
}
