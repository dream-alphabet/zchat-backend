package code.dream.zchat.controller;

import code.dream.zchat.entity.req.group.CreateGroupReq;
import code.dream.zchat.entity.res.common.Result;
import code.dream.zchat.service.IGroupService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 群聊接口
 */
@Slf4j
@Tag(name = "群聊接口")
@RestController
@RequestMapping("/group")
@RequiredArgsConstructor
@Validated
public class GroupController {
    private final IGroupService groupService;

    @PostMapping(value = "", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "创建群聊")
    public Result<String> createGroup(@Validated CreateGroupReq createGroupReq) {
        groupService.createGroup(createGroupReq);
        return Result.success("success");
    }
}
