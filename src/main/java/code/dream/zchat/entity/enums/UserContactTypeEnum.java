package code.dream.zchat.entity.enums;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * 联系人类型枚举
 */
@Getter
@RequiredArgsConstructor
public enum UserContactTypeEnum {
    USER("U", "用户"), GROUP("G", "群聊");

    // 前缀
    private final String prefix;
    // 描述
    private final String desc;
}
