package code.dream.zchat.controller;

import code.dream.zchat.entity.res.Result;
import code.dream.zchat.entity.res.contact.ContactInfoRes;
import code.dream.zchat.service.IUserContactService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.NotEmpty;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 联系人接口
 */
@Slf4j
@Tag(name = "联系人接口")
@RestController
@RequestMapping("/contact")
@RequiredArgsConstructor
@Validated
public class ContactController {
    private final IUserContactService userContactService;

    @GetMapping("/searchExist")
    @Operation(summary = "查询用户/群组是否存在")
    public Result<Boolean> searchExist(@NotEmpty @RequestParam String keyword) {
        boolean result = userContactService.searchExist(keyword);
        return Result.success(result);
    }

    @GetMapping("/contactInfo")
    @Operation(summary = "获取用户/群组信息")
    public Result<ContactInfoRes> getContactInfo(@NotEmpty @RequestParam String contactId) {
        ContactInfoRes result = userContactService.getContactInfo(contactId);
        return Result.success(result);
    }
}
