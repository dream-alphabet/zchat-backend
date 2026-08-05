package code.dream.zchat.entity.res.contact;

import code.dream.zchat.entity.po.UserContact;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
public class UserContactRes extends UserContact {
    @Schema(description = "联系人原始名称")
    private String originName;
}
