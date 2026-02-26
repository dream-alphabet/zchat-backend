package code.dream.zchat.controller;

import code.dream.zchat.entity.res.chat.ChatSessionRes;
import code.dream.zchat.entity.res.common.Result;
import code.dream.zchat.service.IChatSessionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 联系人接口
 */
@Slf4j
@Tag(name = "聊天接口")
@RestController
@RequestMapping("/chat")
@RequiredArgsConstructor
@Validated
public class ChatController {
    private final IChatSessionService chatSessionService;

    @GetMapping("/session/list")
    @Operation(summary = "获取会话列表")
    public Result<List<ChatSessionRes>> getSessionList() {
        List<ChatSessionRes> list = chatSessionService.getSessionList();
        return Result.success(list);
    }
}
