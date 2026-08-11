package code.dream.zchat.entity.res.moments;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 朋友圈动态响应
 */
@Data
@Schema(description = "朋友圈动态响应")
public class MomentsPostRes {
    @Schema(description = "动态ID")
    private Integer id;

    @Schema(description = "发布者用户ID")
    private String userId;

    @Schema(description = "文字内容")
    private String content;

    @Schema(description = "可见类型: 0-公开, 1-私密, 2-部分可见, 3-不给谁看")
    private Integer visibleType;

    @Schema(description = "发布时间")
    private LocalDateTime createTime;

    @Schema(description = "关联的媒体列表")
    private List<MomentsMediaRes> mediaList;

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
}
