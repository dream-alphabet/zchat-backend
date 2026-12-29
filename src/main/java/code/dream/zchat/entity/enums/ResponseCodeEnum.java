package code.dream.zchat.entity.enums;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * 响应码枚举
 */
@Getter
@RequiredArgsConstructor
public enum ResponseCodeEnum {
    SUCCESS(200, "请求成功"),
    NOT_FOUND(404, "请求地址不存在"),
    METHOD_NOT_ALLOWED(405, "请求方式不支持"),
    INTERNAL_ERROR(500, "服务器内部错误, 请联系开发者"),
    PARAMETER_ERROR(601, "请求参数错误"),
    BUSINESS_ERROR(602, "业务异常"),
    UNAUTHORIZED(401, "未登录");

    private final int code;
    private final String message;
}
