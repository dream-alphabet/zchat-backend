package code.dream.zchat.controller;

import code.dream.zchat.entity.req.moments.PublishMomentsReq;
import code.dream.zchat.entity.res.common.PageRes;
import code.dream.zchat.entity.res.common.Result;
import code.dream.zchat.entity.res.moments.MomentsPostRes;
import code.dream.zchat.entity.res.moments.MomentsTimelineRes;
import code.dream.zchat.service.IMomentsPostService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

/**
 * 朋友圈接口
 */
@Tag(name = "朋友圈接口")
@RestController
@RequestMapping("/moments")
@RequiredArgsConstructor
@Validated
public class MomentsController {
    private final IMomentsPostService momentsPostService;

    @PostMapping(value = "/publish", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "发布朋友圈动态")
    public Result<MomentsPostRes> publish(@Valid PublishMomentsReq req) {
        return Result.success(momentsPostService.publish(req));
    }

    @GetMapping("/timeline")
    @Operation(summary = "获取朋友圈时间线")
    public Result<PageRes<MomentsTimelineRes>> getTimeline(
            @Parameter(description = "页码", example = "1") @RequestParam(defaultValue = "1") @Min(1) int page,
            @Parameter(description = "每页条数", example = "10") @RequestParam(defaultValue = "10") @Min(1) @Max(50) int pageSize) {
        return Result.success(momentsPostService.getTimeline(page, pageSize));
    }
}
