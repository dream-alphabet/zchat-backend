package code.dream.zchat.entity.enums;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

import java.util.Objects;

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

    public static CallStatusEnum getByStatus(Integer status) {
        for (CallStatusEnum e : CallStatusEnum.values()) {
            if (Objects.equals(e.status, status)) {
                return e;
            }
        }
        return null;
    }
}
