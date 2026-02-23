package code.dream.zchat.entity.res.common;

import code.dream.zchat.entity.enums.ResponseCodeEnum;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.io.Serializable;

/**
 * 统一响应结果
 * @param <T> 响应数据类型
 */
@Data
@Schema(description = "统一响应结果")
public class Result<T> implements Serializable {
    @Schema(description = "状态码：200成功，其他失败")
    private Integer code; // 状态码：200成功，其他失败
    @Schema(description = "成功或错误信息")
    private String msg; // 成功或错误信息
    @Schema(description = "数据")
    private T data; // 数据

    public static <T> Result<T> success(T data) {
        Result<T> result = new Result<>();
        result.data = data;
        result.msg = ResponseCodeEnum.SUCCESS.getMessage();
        result.code = ResponseCodeEnum.SUCCESS.getCode();
        return result;
    }

    public static <T> Result<T> error(ResponseCodeEnum responseCode) {
        Result<T> result = new Result<>();
        result.msg = responseCode.getMessage();
        result.code = responseCode.getCode();
        return result;
    }
}
