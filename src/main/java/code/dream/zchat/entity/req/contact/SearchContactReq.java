package code.dream.zchat.entity.req.contact;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class SearchContactReq {
    @NotBlank
    @Schema(description = "搜索关键词")
    private String keywords;
}
