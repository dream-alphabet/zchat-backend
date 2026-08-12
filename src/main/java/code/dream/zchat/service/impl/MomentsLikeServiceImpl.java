package code.dream.zchat.service.impl;

import code.dream.zchat.entity.po.MomentsLike;
import code.dream.zchat.mapper.MomentsLikeMapper;
import code.dream.zchat.service.IMomentsLikeService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import org.springframework.stereotype.Service;

/**
 * <p>
 * 朋友圈点赞记录 服务实现类
 * </p>
 *
 * @author dream
 * @since 2026-08-12
 */
@Service
public class MomentsLikeServiceImpl extends ServiceImpl<MomentsLikeMapper, MomentsLike> implements IMomentsLikeService {

    @Override
    public void toggleLike(Integer postId, String userId) {
        LambdaQueryWrapper<MomentsLike> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(MomentsLike::getPostId, postId)
               .eq(MomentsLike::getUserId, userId);

        MomentsLike existing = getOne(wrapper);

        if (existing != null) {
            // 已点赞，取消点赞
            remove(wrapper);
        } else {
            // 未点赞，添加点赞
            MomentsLike like = new MomentsLike();
            like.setPostId(postId);
            like.setUserId(userId);
            save(like);
        }
    }

    @Override
    public boolean hasLiked(Integer postId, String userId) {
        LambdaQueryWrapper<MomentsLike> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(MomentsLike::getPostId, postId)
               .eq(MomentsLike::getUserId, userId);
        return count(wrapper) > 0;
    }
}
