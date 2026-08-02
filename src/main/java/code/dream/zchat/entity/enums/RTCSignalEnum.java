package code.dream.zchat.entity.enums;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum RTCSignalEnum {
    OFFER("offer", "offer"),
    ANSWER("answer", "answer"),
    CANDIDATE("candidate", "candidate"),
    CALL_END("callEnd", "挂断"),
    ESTABLISHED("established", "连接建立成功");

    private final String type;
    private final String desc;
}
