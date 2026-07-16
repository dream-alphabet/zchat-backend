package code.dream.zchat.entity.enums;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum GroupStatusEnum {
    NORMAL(0, "正常"),
    DISSOLVE(1, "解散");

    private final Integer status;
    private final String desc;
}
