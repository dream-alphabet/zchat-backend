package code.dream.zchat.controller;

import code.dream.zchat.entity.req.contact.*;
import code.dream.zchat.entity.res.common.PageRes;
import code.dream.zchat.entity.res.common.Result;
import code.dream.zchat.entity.res.contact.ContactApplyRes;
import code.dream.zchat.entity.res.contact.ContactInfoRes;
import code.dream.zchat.entity.res.contact.UserContactRes;
import code.dream.zchat.exception.AppException;
import code.dream.zchat.service.IUserContactApplyService;
import code.dream.zchat.service.IUserContactService;
import code.dream.zchat.utils.RedisUtils;
import code.dream.zchat.utils.UserContextUtils;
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
    private final RedisUtils redisUtils;

    // 按用户限制查询频率，防止批量枚举邮箱/昵称
    private void checkQueryRateLimit() {
        checkRateLimit("", 60);
    }

    // 通用用户级限流：action 为空时沿用原 rate:contact:{userId} key
    private void checkRateLimit(String action, int limit) {
        String userId = UserContextUtils.getUser().getUserId();
        String key = action.isEmpty()
                ? "rate:contact:" + userId
                : "rate:contact:" + action + ":" + userId;
        if (!redisUtils.tryInc(key, limit, 60)) {
            throw new AppException("操作过于频繁，请稍后再试");
        }
    }

    @GetMapping("/searchExist")
    @Operation(summary = "查询用户/群组是否存在")
    public Result<Boolean> searchExist(@Schema(description = "搜索关键词") @NotEmpty @RequestParam String keyword) {
        checkQueryRateLimit();
        boolean result = userContactService.searchExist(keyword);
        return Result.success(result);
    }

    @GetMapping("/contactInfo")
    @Operation(summary = "获取联系人(用户/群组)信息")
    public Result<ContactInfoRes> getContactInfo(@Schema(description = "联系人id") @NotEmpty @RequestParam String contactId) {
        checkQueryRateLimit();
        ContactInfoRes result = userContactService.getContactInfo(contactId);
        return Result.success(result);
    }

    @PostMapping("/sendApply")
    @Operation(summary = "发送添加朋友申请(用户/群聊)")
    public Result<Integer> sendApply(@Valid @RequestBody SendApplyReq sendApplyReq) {
        checkRateLimit("apply", 20);
        Integer joinType = userContactService.sendApply(sendApplyReq);
        return Result.success(joinType);
    }

    @GetMapping("/apply")
    @Operation(summary = "获取联系人申请列表")
    public Result<PageRes<ContactApplyRes>> getApplyList(@Valid ApplyListReq applyListReq) {
        PageRes<ContactApplyRes> result = userContactApplyService.getApplyList(applyListReq);
        return Result.success(result);
    }

    @PostMapping("/apply/handle")
    @Operation(summary = "处理联系人申请")
    public Result<String> handleApply(@Valid @RequestBody HandleApplyReq handleApplyReq) {
        userContactService.handleApply(handleApplyReq);
        return Result.success("处理成功");
    }

    @GetMapping("/list")
    @Operation(summary = "获取联系人列表")
    public Result<List<UserContactRes>> getContactList(
            @NotNull @Schema(description = "联系人类型") @RequestParam Integer contactType
    ) {
        List<UserContactRes> list = userContactService.getContactList(contactType);
        return Result.success(list);
    }

    @GetMapping("/search")
    @Operation(summary = "搜索联系人")
    public Result<List<UserContactRes>> searchContact(@Valid SearchContactReq searchContactReq) {
        checkQueryRateLimit();
        List<UserContactRes> result = userContactService.searchContact(searchContactReq);
        return Result.success(result);
    }

    @PostMapping("/delete")
    @Operation(summary = "删除联系人")
    public Result<String> delContact(
            @NotNull @Schema(description = "联系人id") @RequestParam String contactId,
            @NotNull @Schema(description = "联系人类型") @RequestParam Integer contactType
    ) {
        userContactService.delContact(contactId, contactType);
        return Result.success("success");
    }

    @PostMapping("/updateSetting")
    @Operation(summary = "更新联系人设置")
    public Result<String> updateContactSetting(@Valid @RequestBody UpdateContactSettingReq updateContactSettingReq) {
        userContactService.updateSetting(updateContactSettingReq);
        return Result.success("success");
    }
}
