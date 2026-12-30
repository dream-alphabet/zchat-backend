package code.dream.zchat.entity.enums;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * 消息状态枚举
 */
@Getter
@RequiredArgsConstructor
public enum MessageStatusEnum {
    SENT(1, "已发送"),
    RECALLED(2, "已撤回");

    private final Integer status;
    private final String desc;
}
