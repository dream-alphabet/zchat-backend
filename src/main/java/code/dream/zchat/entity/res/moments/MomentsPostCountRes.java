package code.dream.zchat.entity.res.moments;

import lombok.Data;

/**
 * 朋友圈动态的点赞/评论总数
 */
@Data
public class MomentsPostCountRes {
    private Integer postId;
    private Long total;
}
