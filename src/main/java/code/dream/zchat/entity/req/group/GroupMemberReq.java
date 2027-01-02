package code.dream.zchat.entity.req.group;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 群成员管理请求参数
 */
@Data
public class GroupMemberReq {
    @NotBlank(message = "用户id不能为空")
    @Size(max = 50, message = "用户id长度不能超过50")
    @Schema(description = "目标用户id")
    private String userId;
}
