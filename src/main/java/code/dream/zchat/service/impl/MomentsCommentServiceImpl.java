package code.dream.zchat.service.impl;

import code.dream.zchat.entity.po.MomentsComment;
import code.dream.zchat.entity.po.MomentsPost;
import code.dream.zchat.entity.po.User;
import code.dream.zchat.entity.req.moments.AddCommentReq;
import code.dream.zchat.entity.res.moments.MomentsCommentRes;
import code.dream.zchat.mapper.MomentsCommentMapper;
import code.dream.zchat.mapper.MomentsPostMapper;
import code.dream.zchat.mapper.UserMapper;
import code.dream.zchat.service.IMomentsCommentService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * <p>
 * 评论表 服务实现类
 * </p>
 *
 * @author dream
 * @since 2026-08-12
 */
@Service
@RequiredArgsConstructor
public class MomentsCommentServiceImpl extends ServiceImpl<MomentsCommentMapper, MomentsComment> implements IMomentsCommentService {

    private final UserMapper userMapper;
    private final MomentsPostMapper momentsPostMapper;

    @Override
    public MomentsCommentRes addComment(Integer postId, String userId, AddCommentReq req) {
        MomentsComment comment = new MomentsComment();
        comment.setPostId(postId);
        comment.setUserId(userId);
        comment.setContent(req.getContent());
        comment.setParentId(req.getParentId());
        comment.setReplyToUserId(req.getReplyToUserId());
        comment.setStatus(0);

        save(comment);

        // 查询评论者信息
        User user = userMapper.selectById(userId);
        String nickname = (user != null) ? user.getNickname() : "未知用户";

        // 查询被回复者昵称
        String replyToNickname = null;
        if (req.getReplyToUserId() != null && !req.getReplyToUserId().isEmpty()) {
            User replyToUser = userMapper.selectById(req.getReplyToUserId());
            replyToNickname = (replyToUser != null) ? replyToUser.getNickname() : "未知用户";
        }

        MomentsCommentRes res = new MomentsCommentRes();
        res.setId(comment.getId());
        res.setPostId(comment.getPostId());
        res.setUserId(comment.getUserId());
        res.setNickname(nickname);
        res.setParentId(comment.getParentId());
        res.setReplyToUserId(comment.getReplyToUserId());
        res.setReplyToNickname(replyToNickname);
        res.setContent(comment.getContent());
        res.setCreateTime(comment.getCreateTime());

        return res;
    }

    @Override
    public void deleteComment(Integer commentId, String userId) {
        // 查询评论
        MomentsComment comment = getById(commentId);
        if (comment == null) {
            throw new RuntimeException("评论不存在");
        }

        // 查询动态，检查当前用户是否为动态发布者
        MomentsPost post = momentsPostMapper.selectById(comment.getPostId());
        if (post == null || !post.getUserId().equals(userId)) {
            throw new RuntimeException("无权限删除此评论");
        }

        // 软删除
        comment.setStatus(-1);
        updateById(comment);
    }
}
