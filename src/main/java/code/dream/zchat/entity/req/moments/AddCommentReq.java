package code.dream.zchat.entity.req.moments;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 添加评论请求
 */
@Data
public class AddCommentReq {

    /**
     * 评论内容
     */
    @NotBlank
    @Size(max = 600)
    private String content;

    /**
     * 父评论ID（null表示一级评论，非空表示回复）
     */
    private Integer parentId;

    /**
     * 回复给哪个用户ID（用于展示 @xxx）
     */
    private String replyToUserId;
}