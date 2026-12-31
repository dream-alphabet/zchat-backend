package code.dream.zchat.entity.res.chat;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

@Data
public class ChatMessageRes {
    @Schema(description = "消息自增ID")
    private Long messageId;
    @Schema(description = "会话ID")
    private String sessionId;
    @Schema(description = "消息类型")
    private Integer messageType;
    @Schema(description = "消息内容")
    private String messageContent;
    @Schema(description = "发送人ID, 如果消息类型为群聊通知时为空")
    private String sendUserId;
    @Schema(description = "发送人用户昵称")
    private String sendUserNickname;
    @Schema(description = "发送时间")
    private Long sendTime;
    @Schema(description = "联系人ID")
    private String contactId;
    @Schema(description = "联系人名称")
    private String contactName;
    @Schema(description = "联系人类型 0:单聊 1:群聊")
    private Integer contactType;
    @Schema(description = "文件id, 消息类型为文件时有值")
    private Integer fileId;
    @Schema(description = "文件名")
    private String fileName;
    @Schema(description = "文件类型")
    private Integer fileType;
    @Schema(description = "文件大小")
    private Long fileSize;
    @Schema(description = "状态 0:正在发送 1:已发送")
    private Integer status;
    @Schema(description = "附加数据, json格式")
    private String data;
    @Schema(description = "客户端消息幂等ID")
    private String clientMsgId;
}
