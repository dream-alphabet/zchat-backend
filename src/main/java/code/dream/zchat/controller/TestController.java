package code.dream.zchat.controller;

import code.dream.zchat.interceptor.AllowPass;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;

@Tag(name = "测试接口")
@AllowPass
@RestController
@RequestMapping("/test")
@RequiredArgsConstructor
public class TestController {
    private final ChatClient chatClient;

    @GetMapping("/chat")
    @Operation(description = "ai聊天(同步)")
    public String chat(@RequestParam String input) {
        return chatClient.prompt().user(input).call().content();
    }

    @GetMapping(value = "/stream", produces = "text/stream;charset=utf-8")
    @Operation(description = "ai聊天(流式)")
    public Flux<String> stream(@RequestParam String input) {
        return chatClient.prompt().user(input).stream().content();
    }
}
