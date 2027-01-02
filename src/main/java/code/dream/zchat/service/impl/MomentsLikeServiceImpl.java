package code.dream.zchat.service.impl;

import code.dream.zchat.entity.po.MomentsLike;
import code.dream.zchat.entity.po.MomentsPost;
import code.dream.zchat.entity.po.User;
import code.dream.zchat.entity.po.UserContact;
import code.dream.zchat.exception.AppException;
import code.dream.zchat.mapper.MomentsLikeMapper;
import code.dream.zchat.mapper.MomentsPostMapper;
import code.dream.zchat.mapper.UserContactMapper;
import code.dream.zchat.mapper.UserMapper;
import code.dream.zchat.service.IMomentsLikeService;
import code.dream.zchat.service.MomentsVisibility;
import code.dream.zchat.utils.TransactionUtils;
import code.dream.zchat.websocket.utils.ChannelContextUtils;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * <p>
 * 朋友圈点赞记录 服务实现类
 * </p>
 *
 * @author dream
 * @since 2026-08-12
 */
@Service
@RequiredArgsConstructor
public class MomentsLikeServiceImpl extends ServiceImpl<MomentsLikeMapper, MomentsLike> implements IMomentsLikeService {

    private final MomentsPostMapper momentsPostMapper;
    private final UserContactMapper userContactMapper;
    private final UserMapper userMapper;
    private final ChannelContextUtils channelContextUtils;

    @Override
    @Transactional
    public boolean toggleLike(Integer postId, String userId) {
        // 校验动态存在、未删除，且当前用户与作者是好友（或作者本人）、可见
        MomentsPost post = momentsPostMapper.selectById(postId);
        UserContact contact = null;
        UserContact reverse = null;
        if (post != null && !userId.equals(post.getUserId())) {
            contact = userContactMapper.findByUserIdAndContactId(userId, post.getUserId());
            reverse = userContactMapper.findByUserIdAndContactId(post.getUserId(), userId);
        }
        if (!MomentsVisibility.canInteract(post, userId, contact, reverse)) {
            throw new AppException("动态不存在");
        }
        LambdaQueryWrapper<MomentsLike> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(MomentsLike::getPostId, postId)
               .eq(MomentsLike::getUserId, userId);

        if (getOne(wrapper) != null) {
            // 已点赞，取消点赞
            remove(wrapper);
            return false;
        }
        // 未点赞直接插入，由主键 (post_id, user_id) 兜底并发双击，避免缺失行上的 FOR UPDATE 间隙锁死锁
        MomentsLike like = new MomentsLike();
        like.setPostId(postId);
        like.setUserId(userId);
        boolean created;
        try {
            created = save(like);
        } catch (org.springframework.dao.DuplicateKeyException e) {
            // 并发双击导致重复插入，另一请求已点赞，最终状态仍是已点赞
            created = false;
        }
        // 给自己点赞不推送，事务提交后再推避免回滚后客户端收到提醒
        if (created && !post.getUserId().equals(userId)) {
            User actor = userMapper.selectById(userId);
            cn.hutool.json.JSONObject payload = new cn.hutool.json.JSONObject();
            payload.set("action", "like");
            payload.set("postId", postId);
            payload.set("userId", userId);
            payload.set("nickname", actor == null || actor.getNickname() == null ? "" : actor.getNickname());
            payload.set("content", "");
            payload.set("createTime", System.currentTimeMillis());
            TransactionUtils.afterCommit(() ->
                    channelContextUtils.sendMomentsInteraction(post.getUserId(), payload));
        }
        return true;
    }
}
