package code.dream.zchat.entity.enums;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * 联系人申请状态枚举
 */
@Getter
@RequiredArgsConstructor
public enum UserContactApplyStatusEnum {
    WAIT_HANDLE(0, "待处理"),
    AGREE(1, "已同意"),
    REJECT(2, "已拒绝");

    private final Integer status;
    private final String desc;

    public static UserContactApplyStatusEnum findByStatus(Integer status) {
        for (UserContactApplyStatusEnum e : UserContactApplyStatusEnum.values()) {
            if (e.status.equals(status)) {
                return e;
            }
        }
        return null;
    }
}
