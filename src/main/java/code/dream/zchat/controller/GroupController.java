package code.dream.zchat.controller;

import code.dream.zchat.entity.req.group.CreateGroupReq;
import code.dream.zchat.entity.req.group.GroupMemberReq;
import code.dream.zchat.entity.req.group.UpdateGroupReq;
import code.dream.zchat.entity.res.common.Result;
import code.dream.zchat.entity.res.contact.UserContactRes;
import code.dream.zchat.entity.res.group.GetGroupSettingsRes;
import code.dream.zchat.interceptor.RateLimit;
import code.dream.zchat.service.IGroupService;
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

    @PostMapping(value = "/create", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "创建群聊")
    @RateLimit(action = "group:create", limit = 5, message = "创建群聊过于频繁，请稍后再试")
    public Result<String> createGroup(@Validated CreateGroupReq createGroupReq) {
        groupService.createGroup(createGroupReq);
        return Result.success("success");
    }

    @GetMapping("/settings/{groupId}")
    @Operation(summary = "获取群聊设置信息")
    @RateLimit(action = "group:query", limit = 60)
    public Result<GetGroupSettingsRes> getGroupSettings(@Schema(description = "群聊id") @PathVariable String groupId) {
        GetGroupSettingsRes result = groupService.getGroupSettings(groupId);
        return Result.success(result);
    }

    @GetMapping("/searchMember")
    @Operation(summary = "搜索群成员")
    @RateLimit(action = "group:query", limit = 60)
    public Result<List<UserContactRes>> searchMember(
            @NotBlank @Schema(description = "搜索关键词") @RequestParam String keywords,
            @NotBlank @Schema(description = "群聊id") @RequestParam String groupId
    ) {
        List<UserContactRes> result = groupService.searchMember(groupId, keywords);
        return Result.success(result);
    }

    @PostMapping("/dissolve/{groupId}")
    @Operation(summary = "解散群聊")
    @RateLimit(action = "group:dissolve", limit = 10)
    public Result<String> dissolve(@Schema(description = "群聊id") @PathVariable String groupId) {
        groupService.dissolve(groupId);
        return Result.success("success");
    }

    @PostMapping("/update/{groupId}")
    @Operation(summary = "更新群聊信息")
    @RateLimit(action = "group:update", limit = 10)
    public Result<String> update(
            @Schema(description = "群聊id") @PathVariable String groupId,
            @Valid @RequestBody UpdateGroupReq updateGroupReq
    ) {
        groupService.updateGroup(groupId, updateGroupReq);
        return Result.success("success");
    }

    @PostMapping("/admin/set/{groupId}")
    @Operation(summary = "任命群管理员")
    @RateLimit(action = "group:manage", limit = 30)
    public Result<String> setAdmin(
            @Schema(description = "群聊id") @PathVariable String groupId,
            @Valid @RequestBody GroupMemberReq groupMemberReq
    ) {
        groupService.setAdmin(groupId, groupMemberReq.getUserId());
        return Result.success("success");
    }

    @PostMapping("/admin/remove/{groupId}")
    @Operation(summary = "撤销群管理员")
    @RateLimit(action = "group:manage", limit = 30)
    public Result<String> removeAdmin(
            @Schema(description = "群聊id") @PathVariable String groupId,
            @Valid @RequestBody GroupMemberReq groupMemberReq
    ) {
        groupService.removeAdmin(groupId, groupMemberReq.getUserId());
        return Result.success("success");
    }

    @PostMapping("/member/remove/{groupId}")
    @Operation(summary = "移出群成员")
    @RateLimit(action = "group:manage", limit = 30)
    public Result<String> removeMember(
            @Schema(description = "群聊id") @PathVariable String groupId,
            @Valid @RequestBody GroupMemberReq groupMemberReq
    ) {
        groupService.removeMember(groupId, groupMemberReq.getUserId());
        return Result.success("success");
    }

    @PostMapping("/transfer/{groupId}")
    @Operation(summary = "转让群主")
    @RateLimit(action = "group:transfer", limit = 10)
    public Result<String> transferOwner(
            @Schema(description = "群聊id") @PathVariable String groupId,
            @Valid @RequestBody GroupMemberReq groupMemberReq
    ) {
        groupService.transferOwner(groupId, groupMemberReq.getUserId());
        return Result.success("success");
    }
}
