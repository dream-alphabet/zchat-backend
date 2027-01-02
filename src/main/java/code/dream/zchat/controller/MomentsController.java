package code.dream.zchat.controller;

import code.dream.zchat.entity.req.moments.AddCommentReq;
import code.dream.zchat.entity.req.moments.PublishMomentsReq;
import code.dream.zchat.entity.req.moments.UpdateBackgroundReq;
import code.dream.zchat.entity.res.common.PageRes;
import code.dream.zchat.entity.res.common.Result;
import code.dream.zchat.entity.res.moments.MomentsCommentRes;
import code.dream.zchat.entity.res.moments.MomentsPostRes;
import code.dream.zchat.entity.res.moments.MomentsTimelineRes;
import code.dream.zchat.interceptor.RateLimit;
import code.dream.zchat.service.IMomentsCommentService;
import code.dream.zchat.service.IMomentsLikeService;
import code.dream.zchat.service.IMomentsPostService;
import code.dream.zchat.utils.UserContextUtils;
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
    private final IMomentsLikeService momentsLikeService;
    private final IMomentsCommentService momentsCommentService;

    @PostMapping(value = "/publish", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "发布朋友圈动态")
    @RateLimit(action = "moments:publish", limit = 10, message = "发布过于频繁，请稍后再试")
    public Result<MomentsPostRes> publish(@Valid PublishMomentsReq req) {
        return Result.success(momentsPostService.publish(req));
    }

    @PostMapping(value = "/updateBackground", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "更新朋友圈背景")
    @RateLimit(action = "moments:background", limit = 10)
    public Result<String> updateBackground(@Valid UpdateBackgroundReq req) {
        momentsPostService.updateBackground(req);
        return Result.success("success");
    }

    @GetMapping("/timeline")
    @Operation(summary = "获取朋友圈时间线")
    @RateLimit(action = "moments:timeline", limit = 60)
    public Result<PageRes<MomentsTimelineRes>> getTimeline(
            @Parameter(description = "页码", example = "1") @RequestParam(defaultValue = "1") @Min(1) @Max(10000) int page,
            @Parameter(description = "每页条数", example = "10") @RequestParam(defaultValue = "10") @Min(1) @Max(50) int pageSize) {
        return Result.success(momentsPostService.getTimeline(page, pageSize));
    }

    @GetMapping("/user/{userId}")
    @Operation(summary = "获取指定用户的动态列表")
    @RateLimit(action = "moments:timeline", limit = 60)
    public Result<PageRes<MomentsTimelineRes>> getUserTimeline(
            @Parameter(description = "目标用户ID") @PathVariable("userId") String userId,
            @Parameter(description = "页码", example = "1") @RequestParam(defaultValue = "1") @Min(1) @Max(10000) int page,
            @Parameter(description = "每页条数", example = "10") @RequestParam(defaultValue = "10") @Min(1) @Max(50) int pageSize) {
        return Result.success(momentsPostService.getUserTimeline(userId, page, pageSize));
    }

    @PostMapping("/{postId}/like")
    @Operation(summary = "点赞/取消点赞")
    @RateLimit(action = "moments:like", limit = 60)
    public Result<Boolean> toggleLike(
            @Parameter(description = "动态ID") @PathVariable("postId") Integer postId) {
        String userId = UserContextUtils.getUser().getUserId();
        return Result.success(momentsLikeService.toggleLike(postId, userId));
    }

    @PostMapping("/{postId}/delete")
    @Operation(summary = "删除朋友圈动态（仅发布者可操作）")
    @RateLimit(action = "moments:post:delete", limit = 30)
    public Result<Boolean> deletePost(
            @Parameter(description = "动态ID") @PathVariable("postId") Integer postId) {
        String userId = UserContextUtils.getUser().getUserId();
        momentsPostService.deletePost(postId, userId);
        return Result.success(true);
    }

    @GetMapping("/{postId}/comments")
    @Operation(summary = "分页获取动态评论（按时间倒序）")
    @RateLimit(action = "moments:comments", limit = 60)
    public Result<PageRes<MomentsCommentRes>> getComments(
            @Parameter(description = "动态ID") @PathVariable("postId") Integer postId,
            @Parameter(description = "页码", example = "1") @RequestParam(defaultValue = "1") @Min(1) @Max(10000) int page,
            @Parameter(description = "每页条数", example = "50") @RequestParam(defaultValue = "50") @Min(1) @Max(200) int pageSize) {
        String userId = UserContextUtils.getUser().getUserId();
        return Result.success(momentsCommentService.getCommentList(postId, userId, page, pageSize));
    }

    @PostMapping("/{postId}/comment")
    @Operation(summary = "添加评论")
    @RateLimit(action = "moments:comment", limit = 30, message = "评论过于频繁，请稍后再试")
    public Result<MomentsCommentRes> addComment(
            @Parameter(description = "动态ID") @PathVariable("postId") Integer postId,
            @RequestBody @Valid AddCommentReq req) {
        String userId = UserContextUtils.getUser().getUserId();
        MomentsCommentRes comment = momentsCommentService.addComment(postId, userId, req);
        return Result.success(comment);
    }

    @PostMapping("/comment/{commentId}/delete")
    @Operation(summary = "删除评论（仅动态发布者可操作），返回实际删除条数")
    @RateLimit(action = "moments:comment:delete", limit = 30)
    public Result<Integer> deleteComment(
            @Parameter(description = "评论ID") @PathVariable("commentId") Integer commentId) {
        String userId = UserContextUtils.getUser().getUserId();
        return Result.success(momentsCommentService.deleteComment(commentId, userId));
    }
}
