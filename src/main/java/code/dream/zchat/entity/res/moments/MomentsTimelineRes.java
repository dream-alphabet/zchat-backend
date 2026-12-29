package code.dream.zchat.entity.res.moments;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 朋友圈时间线响应（含用户信息 + 媒体 + 点赞 + 评论）
 */
@Data
@Schema(description = "朋友圈时间线响应")
public class MomentsTimelineRes {
    @Schema(description = "动态ID")
    private Integer postId;

    @Schema(description = "发布者用户ID")
    private String userId;

    @Schema(description = "发布者昵称")
    private String nickname;

    @Schema(description = "文字内容")
    private String content;

    @Schema(description = "可见类型")
    private Integer visibleType;

    @Schema(description = "发布时间")
    private LocalDateTime createTime;

    @Schema(description = "当前用户是否已点赞")
    private Boolean liked;

    @Schema(description = "媒体列表")
    private List<MomentsMediaRes> mediaList;

    @Schema(description = "点赞用户列表")
    private List<MomentsLikeRes> likeList;

    @Schema(description = "点赞总数")
    private Long likeCount;

    @Schema(description = "评论列表")
    private List<MomentsCommentRes> commentList;

    @Schema(description = "评论总数")
    private Long commentCount;

    @Data
    @Schema(description = "媒体资源")
    public static class MomentsMediaRes {
        @Schema(description = "媒体类型: 1-图片, 2-视频")
        private Integer mediaType;
        @Schema(description = "文件ID")
        private Integer fileId;
        @Schema(description = "文件名")
        private String fileName;
        @Schema(description = "排序序号")
        private Integer sortOrder;
    }

    @Data
    @Schema(description = "点赞信息")
    public static class MomentsLikeRes {
        @Schema(description = "用户ID")
        private String userId;
        @Schema(description = "用户昵称")
        private String nickname;
    }
}
