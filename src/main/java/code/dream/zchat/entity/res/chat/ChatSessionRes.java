package code.dream.zchat.entity.res.chat;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

@Data
public class ChatSessionRes {
    @Schema(description = "会话id")
    private String sessionId;
    @Schema(description = "联系人id")
    private String contactId;
    @Schema(description = "联系人类型")
    private Integer contactType;
    @Schema(description = "备注")
    private String remark;
    @Schema(description = "联系人原始名称")
    private String originName;
    @Schema(description = "最后一条消息")
    private String lastMessage;
    @Schema(description = "最后接受消息时间(时间戳毫秒)")
    private Long lastReceiveTime;
    @Schema(description = "消息免打扰 0:关闭 1:开启")
    private Integer disturb;
    @Schema(description = "会话置顶 0:未置顶 1:置顶")
    private Integer isTop;
}
