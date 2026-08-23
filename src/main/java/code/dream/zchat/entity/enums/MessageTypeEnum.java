package code.dream.zchat.entity.enums;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

import java.util.Objects;

/**
 * 消息类型枚举
 */
@Getter
@RequiredArgsConstructor
public enum MessageTypeEnum {
    TEXT(0, "", "文本消息"),
    FILE(1, "", "文件消息"),
    VIDEO_CALL(2, "", "视频通话"),
    VOICE_CALL(3, "", "视频通话"),
    RTC_SIGNAL(4, "", "webrtc信令消息"),
    SYSTEM_NOTICE(5, "", "系统通知"),
    PERSONAL_CARD(6, "", "名片(用户/群聊)"),
    VOICE(7, "", "语音消息"),
    CHAT_RECORD(8, "", "聊天记录");

    private final Integer type;
    private final String initMsg;
    private final String desc;

    public static MessageTypeEnum getByType(Integer type) {
        for (MessageTypeEnum e : MessageTypeEnum.values()) {
            if (Objects.equals(e.type, type)) {
                return e;
            }
        }
        return null;
    }
}
