package code.dream.zchat.entity.req.contact;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class SearchContactReq {
    @NotBlank
    @Schema(description = "搜索关键词")
    private String keywords;
    @Schema(description = "搜索的联系人类型，null则表示都要查", nullable = true)
    private Integer contactType;
}
