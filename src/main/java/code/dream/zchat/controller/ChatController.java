package code.dream.zchat.controller;

import code.dream.zchat.entity.req.chat.GetMsgListReq;
import code.dream.zchat.entity.req.chat.SendMsgReq;
import code.dream.zchat.entity.req.chat.ShareMsgReq;
import code.dream.zchat.entity.res.chat.ChatMessageRes;
import code.dream.zchat.entity.res.chat.ChatSessionRes;
import code.dream.zchat.entity.res.common.PageRes;
import code.dream.zchat.entity.res.common.Result;
import code.dream.zchat.service.IChatMessageService;
import code.dream.zchat.service.IChatSessionService;
import code.dream.zchat.utils.UserContextUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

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
    private final IChatMessageService chatMessageService;

    @GetMapping("/session/list")
    @Operation(summary = "获取会话列表")
    public Result<List<ChatSessionRes>> getSessionList() {
        List<ChatSessionRes> list = chatSessionService.getSessionList();
        return Result.success(list);
    }

    @PostMapping(value = "/send", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "发送消息")
    public Result<ChatMessageRes> send(@Valid SendMsgReq sendMsgReq) {
        String currUserId = UserContextUtils.getUser().getUserId();
        ChatMessageRes res = chatSessionService.sendMessage(sendMsgReq, currUserId);
        return Result.success(res);
    }

    @GetMapping("/message/list")
    @Operation(summary = "获取消息列表")
    public Result<PageRes<ChatMessageRes>> getMessageList(@Valid GetMsgListReq getMsgListReq) {
        PageRes<ChatMessageRes> result = chatMessageService.getMsgList(getMsgListReq);
        return Result.success(result);
    }

    @GetMapping("/message/recall/{messageId}")
    @Operation(summary = "撤回消息")
    public Result<String> recall(@Schema(description = "消息id") @PathVariable("messageId") Long messageId) {
        chatMessageService.recall(messageId);
        return Result.success("success");
    }

    @PostMapping("/message/share")
    @Operation(summary = "转发消息")
    public Result<ChatMessageRes> share(@Valid @RequestBody ShareMsgReq shareMsgReq) {
        ChatMessageRes message = chatMessageService.share(shareMsgReq);
        return Result.success(message);
    }
}
