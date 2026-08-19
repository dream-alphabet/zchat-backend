package code.dream.zchat.entity.req.user;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

@Data
public class UpdateUserInfoReq {
    @Schema(description = "性别 0:女 1:男", nullable = true)
    private Integer gender;
    @Schema(description = "个性签名，最长200字(空字符串表示清空)", nullable = true)
    private String personDesc;
    @Schema(description = "添加类型 0:不需要同意直接加 1:需要验证", nullable = true)
    private Integer joinType;
}
