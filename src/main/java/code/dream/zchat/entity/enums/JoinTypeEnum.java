package code.dream.zchat.entity.enums;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * 添加类型枚举
 */
@Getter
@RequiredArgsConstructor
public enum JoinTypeEnum {
    DIRECT_ADD(0, "直接添加"), NEED_CHECK(1, "需要审核");

    private final Integer type;
    private final String desc;
}
