package code.dream.zchat.entity.enums;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * 通话状态枚举
 */
@Getter
@RequiredArgsConstructor
public enum CallStatusEnum {
    NORMAL(1, "正常接听"),
    REJECT(2, "拒绝接听"),
    ABNORMAL(3, "异常挂断");

    private final Integer status;
    private final String desc;
}
