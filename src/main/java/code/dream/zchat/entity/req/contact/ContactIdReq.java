package code.dream.zchat.entity.req.contact;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class ContactIdReq {
    @NotBlank
    @Schema(description = "联系人id")
    private String contactId;
}
