package code.dream.zchat.controller;

import code.dream.zchat.entity.req.contact.*;
import code.dream.zchat.entity.res.common.PageRes;
import code.dream.zchat.entity.res.common.Result;
import code.dream.zchat.entity.res.contact.ContactApplyRes;
import code.dream.zchat.entity.res.contact.ContactInfoRes;
import code.dream.zchat.entity.res.contact.UserContactRes;
import code.dream.zchat.interceptor.RateLimit;
import code.dream.zchat.service.IUserContactApplyService;
import code.dream.zchat.service.IUserContactService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 联系人接口
 */
@Tag(name = "联系人接口")
@RestController
@RequestMapping("/contact")
@RequiredArgsConstructor
@Validated
public class ContactController {
    private final IUserContactService userContactService;
    private final IUserContactApplyService userContactApplyService;

    @GetMapping("/searchExist")
    @Operation(summary = "查询用户/群组是否存在")
    @RateLimit(action = "contact", limit = 60)
    public Result<Boolean> searchExist(@Schema(description = "搜索关键词") @NotEmpty @RequestParam String keyword) {
        boolean result = userContactService.searchExist(keyword);
        return Result.success(result);
    }

    @GetMapping("/contactInfo")
    @Operation(summary = "获取联系人(用户/群组)信息")
    @RateLimit(action = "contact", limit = 60)
    public Result<ContactInfoRes> getContactInfo(@Schema(description = "联系人id") @NotEmpty @RequestParam String contactId) {
        ContactInfoRes result = userContactService.getContactInfo(contactId);
        return Result.success(result);
    }

    @PostMapping("/sendApply")
    @Operation(summary = "发送添加朋友申请(用户/群聊)")
    @RateLimit(action = "contact:apply", limit = 20)
    public Result<Integer> sendApply(@Valid @RequestBody SendApplyReq sendApplyReq) {
        Integer joinType = userContactService.sendApply(sendApplyReq);
        return Result.success(joinType);
    }

    @GetMapping("/apply")
    @Operation(summary = "获取联系人申请列表")
    @RateLimit(action = "contact", limit = 60)
    public Result<PageRes<ContactApplyRes>> getApplyList(@Valid ApplyListReq applyListReq) {
        PageRes<ContactApplyRes> result = userContactApplyService.getApplyList(applyListReq);
        return Result.success(result);
    }

    @PostMapping("/apply/handle")
    @Operation(summary = "处理联系人申请")
    @RateLimit(action = "contact:handle", limit = 30)
    public Result<String> handleApply(@Valid @RequestBody HandleApplyReq handleApplyReq) {
        userContactService.handleApply(handleApplyReq);
        return Result.success("处理成功");
    }

    @GetMapping("/list")
    @Operation(summary = "获取联系人列表")
    @RateLimit(action = "contact", limit = 60)
    public Result<List<UserContactRes>> getContactList(
            @NotNull @Schema(description = "联系人类型") @RequestParam Integer contactType
    ) {
        List<UserContactRes> list = userContactService.getContactList(contactType);
        return Result.success(list);
    }

    @GetMapping("/search")
    @Operation(summary = "搜索联系人")
    @RateLimit(action = "contact", limit = 60)
    public Result<List<UserContactRes>> searchContact(@Valid SearchContactReq searchContactReq) {
        List<UserContactRes> result = userContactService.searchContact(searchContactReq);
        return Result.success(result);
    }

    @PostMapping("/delete")
    @Operation(summary = "删除联系人")
    @RateLimit(action = "contact:delete", limit = 30)
    public Result<String> delContact(
            @NotNull @Schema(description = "联系人id") @RequestParam String contactId,
            @NotNull @Schema(description = "联系人类型") @RequestParam Integer contactType
    ) {
        userContactService.delContact(contactId, contactType);
        return Result.success("success");
    }

    @PostMapping("/updateSetting")
    @Operation(summary = "更新联系人设置")
    @RateLimit(action = "contact:update", limit = 30)
    public Result<String> updateContactSetting(@Valid @RequestBody UpdateContactSettingReq updateContactSettingReq) {
        userContactService.updateSetting(updateContactSettingReq);
        return Result.success("success");
    }

    @PostMapping("/block")
    @Operation(summary = "拉黑好友")
    @RateLimit(action = "contact:block", limit = 30)
    public Result<String> blockContact(@Valid @RequestBody ContactIdReq req) {
        userContactService.blockContact(req.getContactId());
        return Result.success("success");
    }

    @PostMapping("/unblock")
    @Operation(summary = "解除拉黑")
    @RateLimit(action = "contact:unblock", limit = 30)
    public Result<String> unblockContact(@Valid @RequestBody ContactIdReq req) {
        userContactService.unblockContact(req.getContactId());
        return Result.success("success");
    }

    @GetMapping("/blacklist")
    @Operation(summary = "获取黑名单")
    @RateLimit(action = "contact", limit = 60)
    public Result<List<UserContactRes>> getBlacklist() {
        return Result.success(userContactService.getBlacklist());
    }
}
