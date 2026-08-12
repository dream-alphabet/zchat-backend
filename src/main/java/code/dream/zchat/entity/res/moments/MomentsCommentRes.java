package code.dream.zchat.entity.res.moments;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 评论详情响应
 */
@Data
public class MomentsCommentRes {

    /**
     * 评论ID
     */
    private Integer id;

    /**
     * 动态ID
     */
    private Integer postId;

    /**
     * 评论者ID
     */
    private String userId;

    /**
     * 评论者昵称
     */
    private String nickname;

    /**
     * 父评论ID
     */
    private Integer parentId;

    /**
     * 回复给哪个用户ID
     */
    private String replyToUserId;

    /**
     * 回复给哪个用户昵称
     */
    private String replyToNickname;

    /**
     * 评论内容
     */
    private String content;

    /**
     * 创建时间
     */
    private LocalDateTime createTime;
}