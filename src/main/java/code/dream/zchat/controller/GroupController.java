package code.dream.zchat.controller;

import code.dream.zchat.entity.req.group.CreateGroupReq;
import code.dream.zchat.entity.req.group.UpdateGroupReq;
import code.dream.zchat.entity.res.common.Result;
import code.dream.zchat.entity.res.contact.UserContactRes;
import code.dream.zchat.entity.res.group.GetGroupSettingsRes;
import code.dream.zchat.exception.AppException;
import code.dream.zchat.service.IGroupService;
import code.dream.zchat.utils.RedisUtils;
import code.dream.zchat.utils.UserContextUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 群聊接口
 */
@Tag(name = "群聊接口")
@RestController
@RequestMapping("/group")
@RequiredArgsConstructor
@Validated
public class GroupController {
    private final IGroupService groupService;
    private final RedisUtils redisUtils;

    @PostMapping(value = "/create", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "创建群聊")
    public Result<String> createGroup(@Validated CreateGroupReq createGroupReq) {
        String userId = UserContextUtils.getUser().getUserId();
        if (!redisUtils.tryInc("rate:group:create:" + userId, 5, 60)) {
            throw new AppException("创建群聊过于频繁，请稍后再试");
        }
        groupService.createGroup(createGroupReq);
        return Result.success("success");
    }

    @GetMapping("/settings/{groupId}")
    @Operation(summary = "获取群聊设置信息")
    public Result<GetGroupSettingsRes> getGroupSettings(@Schema(description = "群聊id") @PathVariable String groupId) {
        GetGroupSettingsRes result = groupService.getGroupSettings(groupId);
        return Result.success(result);
    }

    @GetMapping("/searchMember")
    @Operation(summary = "搜索群成员")
    public Result<List<UserContactRes>> searchMember(
            @NotBlank @Schema(description = "搜索关键词") @RequestParam String keywords,
            @NotBlank @Schema(description = "群聊id") @RequestParam String groupId
    ) {
        List<UserContactRes> result = groupService.searchMember(groupId, keywords);
        return Result.success(result);
    }

    @PostMapping("/dissolve/{groupId}")
    @Operation(summary = "解散群聊")
    public Result<String> dissolve(@Schema(description = "群聊id") @PathVariable String groupId) {
        groupService.dissolve(groupId);
        return Result.success("success");
    }

    @PostMapping("/update/{groupId}")
    @Operation(summary = "更新群聊信息")
    public Result<String> update(
            @Schema(description = "群聊id") @PathVariable String groupId,
            @Valid @RequestBody UpdateGroupReq updateGroupReq
    ) {
        groupService.updateGroup(groupId, updateGroupReq);
        return Result.success("success");
    }
}
