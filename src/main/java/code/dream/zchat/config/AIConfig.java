package code.dream.zchat.config;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.MessageChatMemoryAdvisor;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;
import org.springframework.ai.chat.memory.repository.jdbc.JdbcChatMemoryRepository;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import static code.dream.zchat.constants.Constants.ROBOT_AI_SYSTEM_PROMPT;

/**
 * ai配置类
 */
@Configuration
public class AIConfig {
    // 定义ChatMemory实现(jdbc)
    @Bean
    public MessageChatMemoryAdvisor chatMemoryAdvisor(JdbcChatMemoryRepository repository) {
        MessageWindowChatMemory chatMemory = MessageWindowChatMemory
                .builder()
                .chatMemoryRepository(repository)
                .build();
        return MessageChatMemoryAdvisor.builder(chatMemory).build();
    }

    // 定义ChatClient(挂机器人系统提示)
    @Bean
    public ChatClient chatClient(OpenAiChatModel chatModel, MessageChatMemoryAdvisor chatMemoryAdvisor) {
        return ChatClient.builder(chatModel)
                .defaultAdvisors(chatMemoryAdvisor)
                .defaultSystem(ROBOT_AI_SYSTEM_PROMPT)
                .build();
    }
}
