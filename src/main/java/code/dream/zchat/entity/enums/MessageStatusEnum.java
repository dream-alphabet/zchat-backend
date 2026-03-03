package code.dream.zchat.entity.enums;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * 消息状态枚举
 */
@Getter
@RequiredArgsConstructor
public enum MessageStatusEnum {
    SENDING(0, "发送中"), SENT(1, "已发送");

    private final Integer status;
    private final String desc;
}
