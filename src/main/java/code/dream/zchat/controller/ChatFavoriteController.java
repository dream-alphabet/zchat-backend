package code.dream.zchat.controller;

import code.dream.zchat.entity.req.chat.FavoriteMsgReq;
import code.dream.zchat.entity.res.chat.ChatFavoriteRes;
import code.dream.zchat.entity.res.common.PageRes;
import code.dream.zchat.entity.res.common.Result;
import code.dream.zchat.interceptor.RateLimit;
import code.dream.zchat.service.IChatFavoriteService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

@Tag(name = "消息收藏接口")
@RestController
@RequestMapping("/chat/favorite")
@RequiredArgsConstructor
@Validated
public class ChatFavoriteController {
    private final IChatFavoriteService chatFavoriteService;

    @PostMapping("/add")
    @Operation(summary = "收藏消息")
    @RateLimit(action = "chat:favorite:add", limit = 30)
    public Result<String> add(@Valid @RequestBody FavoriteMsgReq req) {
        chatFavoriteService.add(req.getMessageIds());
        return Result.success("success");
    }

    @PostMapping("/remove/{id}")
    @Operation(summary = "取消收藏")
    @RateLimit(action = "chat:favorite:remove", limit = 60)
    public Result<String> remove(@Schema(description = "收藏id") @PathVariable("id") Long id) {
        chatFavoriteService.remove(id);
        return Result.success("success");
    }

    @GetMapping("/list")
    @Operation(summary = "获取收藏列表")
    @RateLimit(action = "chat:favorite", limit = 60)
    public Result<PageRes<ChatFavoriteRes>> list(
            @Schema(description = "页码") @RequestParam(value = "page", defaultValue = "1")
            @Min(value = 1, message = "页码必须大于0") @Max(value = 10000, message = "页码不能超过10000") Integer page,
            @Schema(description = "每页条数") @RequestParam(value = "pageSize", defaultValue = "20")
            @Min(value = 1, message = "每页条数必须大于0") @Max(value = 100, message = "每页条数最多100") Integer pageSize) {
        return Result.success(chatFavoriteService.list(page, pageSize));
    }
}
