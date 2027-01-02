package code.dream.zchat.entity.res.group;

import code.dream.zchat.entity.po.Group;
import code.dream.zchat.entity.res.contact.UserContactRes;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;

@Data
public class GetGroupSettingsRes {
    @Schema(description = "群聊成员列表，最多24个")
    private List<UserContactRes> members;
    @Schema(description = "群聊信息")
    private Group group;
    @Schema(description = "管理员用户id列表")
    private List<String> adminUserIds;
}
