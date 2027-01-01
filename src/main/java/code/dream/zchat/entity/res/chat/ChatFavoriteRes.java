package code.dream.zchat.entity.res.chat;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

@Data
public class ChatFavoriteRes {
    @Schema(description = "收藏id")
    private Long id;
    @Schema(description = "原消息id")
    private Long messageId;
    @Schema(description = "消息类型")
    private Integer messageType;
    @Schema(description = "收藏时的消息内容")
    private String messageContent;
    @Schema(description = "发送人id")
    private String sendUserId;
    @Schema(description = "发送人昵称")
    private String sendUserNickname;
    @Schema(description = "消息发送时间")
    private Long sendTime;
    @Schema(description = "来源会话联系人id")
    private String contactId;
    @Schema(description = "来源会话类型 0:单聊 1:群聊")
    private Integer contactType;
    @Schema(description = "文件id")
    private Integer fileId;
    @Schema(description = "文件名")
    private String fileName;
    @Schema(description = "文件类型")
    private Integer fileType;
    @Schema(description = "文件大小")
    private Long fileSize;
    @Schema(description = "附加数据快照")
    private String data;
    @Schema(description = "收藏时间")
    private Long createTime;
    @Schema(description = "原消息已撤回失效 0:正常 1:已失效")
    private Integer invalid;
}
