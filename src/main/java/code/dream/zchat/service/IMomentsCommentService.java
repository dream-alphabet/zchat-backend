package code.dream.zchat.service;

import code.dream.zchat.entity.po.MomentsComment;
import code.dream.zchat.entity.req.moments.AddCommentReq;
import code.dream.zchat.entity.res.common.PageRes;
import code.dream.zchat.entity.res.moments.MomentsCommentRes;
import com.baomidou.mybatisplus.extension.service.IService;

/**
 * <p>
 * 评论表 服务类
 * </p>
 *
 * @author dream
 * @since 2026-08-12
 */
public interface IMomentsCommentService extends IService<MomentsComment> {

    /**
     * 添加评论
     *
     * @param postId   动态ID
     * @param userId   评论者ID
     * @param req      评论请求
     * @return 评论详情
     */
    MomentsCommentRes addComment(Integer postId, String userId, AddCommentReq req);

    /**
     * 删除评论（软删除，仅动态发布者可操作）
     *
     * @param commentId 评论ID
     * @param userId    操作者ID（需为动态发布者）
     * @return 实际软删除的评论条数（含级联子回复）
     */
    int deleteComment(Integer commentId, String userId);

    /**
     * 分页获取动态评论（按时间倒序，最新一页在前）
     */
    PageRes<MomentsCommentRes> getCommentList(Integer postId, String userId, int page, int pageSize);
}
