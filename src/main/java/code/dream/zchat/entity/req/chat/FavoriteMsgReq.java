package code.dream.zchat.entity.req.chat;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

@Data
public class FavoriteMsgReq {
    @NotEmpty(message = "请选择消息")
    @Size(max = 100, message = "最多收藏100条消息")
    @Schema(description = "消息id列表")
    private List<@NotNull(message = "消息id不能为空") Long> messageIds;
}
