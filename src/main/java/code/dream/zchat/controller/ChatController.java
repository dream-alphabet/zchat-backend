package code.dream.zchat.controller;

import code.dream.zchat.entity.req.chat.GetMsgListReq;
import code.dream.zchat.entity.req.chat.SearchMsgReq;
import code.dream.zchat.entity.req.chat.SendMsgReq;
import code.dream.zchat.entity.req.chat.ShareMsgReq;
import code.dream.zchat.entity.req.chat.UnreadSyncReq;
import code.dream.zchat.entity.res.chat.ChatMessageRes;
import code.dream.zchat.entity.res.chat.ChatSessionRes;
import code.dream.zchat.entity.res.common.PageRes;
import code.dream.zchat.entity.res.common.Result;
import code.dream.zchat.exception.AppException;
import code.dream.zchat.interceptor.RateLimit;
import code.dream.zchat.service.IChatMessageService;
import code.dream.zchat.service.IChatSessionService;
import code.dream.zchat.utils.RedisUtils;
import code.dream.zchat.utils.UserContextUtils;
import code.dream.zchat.websocket.entity.UnreadCountDO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 聊天接口
 */
@Tag(name = "聊天接口")
@RestController
@RequestMapping("/chat")
@RequiredArgsConstructor
@Validated
public class ChatController {
    private final IChatSessionService chatSessionService;
    private final IChatMessageService chatMessageService;
    private final RedisUtils redisUtils;

    @GetMapping("/session/list")
    @Operation(summary = "获取会话列表")
    @RateLimit(action = "chat:sessions", limit = 60)
    public Result<List<ChatSessionRes>> getSessionList() {
        List<ChatSessionRes> list = chatSessionService.getSessionList();
        return Result.success(list);
    }

    @PostMapping("/unread/sync")
    @Operation(summary = "按客户端游标同步未读数")
    @RateLimit(action = "chat:unread", limit = 60)
    public Result<List<UnreadCountDO>> syncUnread(@Valid @RequestBody UnreadSyncReq req) {
        return Result.success(chatSessionService.syncUnread(req));
    }

    @PostMapping(value = "/send", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "发送消息")
    public Result<ChatMessageRes> send(@Valid SendMsgReq sendMsgReq) {
        // 系统通知只能由服务端内部生成，禁止客户端伪造
        if (Integer.valueOf(5).equals(sendMsgReq.getMessageType())) {
            throw new AppException("消息类型无效");
        }
        String currUserId = UserContextUtils.getUser().getUserId();
        return Result.success(runSendWithRateLimit(currUserId,
                () -> chatSessionService.sendMessage(sendMsgReq, currUserId)));
    }

    @GetMapping("/message/list")
    @Operation(summary = "获取消息列表")
    @RateLimit(action = "chat:message", limit = 60)
    public Result<PageRes<ChatMessageRes>> getMessageList(@Valid GetMsgListReq getMsgListReq) {
        PageRes<ChatMessageRes> result = chatMessageService.getMsgList(getMsgListReq);
        return Result.success(result);
    }

    @PostMapping("/message/recall/{messageId}")
    @Operation(summary = "撤回消息")
    @RateLimit(action = "chat:recall", limit = 30)
    public Result<String> recall(@Schema(description = "消息id") @PathVariable("messageId") Long messageId) {
        chatMessageService.recall(messageId);
        return Result.success("success");
    }

    @GetMapping("/message/search")
    @Operation(summary = "搜索聊天记录")
    @RateLimit(action = "chat:search", limit = 60)
    public Result<PageRes<ChatMessageRes>> search(@Valid SearchMsgReq searchMsgReq) {
        return Result.success(chatMessageService.searchMsgList(searchMsgReq));
    }

    @GetMapping("/message/pageNum")
    @Operation(summary = "获取消息所在页码")
    @RateLimit(action = "chat:pageNum", limit = 60)
    public Result<Integer> getMsgPageNum(@Schema(description = "消息id") @RequestParam("messageId") Long messageId,
                                         @Schema(description = "每页条数") @RequestParam(value = "pageSize", defaultValue = "20")
                                         @jakarta.validation.constraints.Min(1) @jakarta.validation.constraints.Max(100) Integer pageSize) {
        return Result.success(chatMessageService.getMsgPageNum(messageId, pageSize));
    }

    @PostMapping("/message/share")
    @Operation(summary = "转发消息")
    public Result<ChatMessageRes> share(@Valid @RequestBody ShareMsgReq shareMsgReq) {
        String currUserId = UserContextUtils.getUser().getUserId();
        // 转发同样会插入消息并推送，和直接发送共用一份用户级发送限流
        return Result.success(runSendWithRateLimit(currUserId, () -> chatMessageService.share(shareMsgReq)));
    }

    // 发送/转发共用：不可退还的请求次数闸门 + 可退还的发送配额。
    // 闸门保证校验失败请求不能靠退款绕过限流；发送配额只统计真正成功的发送。
    private <T> T runSendWithRateLimit(String userId, java.util.function.Supplier<T> action) {
        if (!redisUtils.tryInc("rate:chat:attempt:" + userId, 120, 60)) {
            throw new AppException("发送过于频繁，请稍后再试");
        }
        // 按分钟分桶，晚到的失败请求退款只落在旧桶，不会扣掉下一分钟的计数
        String rateKey = "rate:chat:send:" + userId + ":" + (System.currentTimeMillis() / 60_000);
        if (!redisUtils.tryInc(rateKey, 60, 60)) {
            throw new AppException("发送过于频繁，请稍后再试");
        }
        try {
            return action.get();
        } catch (AppException e) {
            // 校验失败等未真正发送的请求不占发送配额
            redisUtils.decr(rateKey);
            throw e;
        }
    }

}
