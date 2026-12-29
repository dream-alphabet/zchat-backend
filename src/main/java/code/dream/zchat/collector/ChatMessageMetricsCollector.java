package code.dream.zchat.collector;

import code.dream.zchat.entity.enums.MessageTypeEnum;
import code.dream.zchat.entity.po.ChatMessage;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 聊天消息指标收集器
 */
@Component
@RequiredArgsConstructor
public class ChatMessageMetricsCollector {
    private final MeterRegistry meterRegistry;

    // 缓存已创建的指标，避免重复创建
    private final ConcurrentHashMap<String, Counter> chatMessageCounterMap = new ConcurrentHashMap<>();

    /**
     * 记录聊天消息发送次数
     */
    public void recordChatMessage(ChatMessage chatMessage) {
        // 只保留低基数标签，避免按 session/用户维度无限创建指标导致内存持续增长
        String key = String.valueOf(chatMessage.getMessageType());
        Counter counter = chatMessageCounterMap.computeIfAbsent(key, k ->
                Counter
                        .builder("chat_message_total")
                        .description("聊天消息发送总次数")
                        .tag("message_type", Objects.requireNonNull(MessageTypeEnum.getByType(chatMessage.getMessageType())).getDesc())
                        .register(meterRegistry)
        );
        counter.increment();
    }
}
