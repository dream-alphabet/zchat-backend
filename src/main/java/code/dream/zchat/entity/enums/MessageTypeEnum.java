package code.dream.zchat.entity.enums;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

import java.util.Objects;

/**
 * 消息类型枚举
 */
@Getter
@RequiredArgsConstructor
public enum MessageTypeEnum {
    TEXT(0, "", "文本消息"),
    FILE(1, "", "文件消息");

    private final Integer type;
    private final String initMsg;
    private final String desc;

    public static MessageTypeEnum getByType(Integer type) {
        for (MessageTypeEnum e : MessageTypeEnum.values()) {
            if (Objects.equals(e.type, type)) {
                return e;
            }
        }
        return null;
    }
}
