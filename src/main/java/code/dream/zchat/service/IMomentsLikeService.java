package code.dream.zchat.service;

import code.dream.zchat.entity.po.MomentsLike;
import com.baomidou.mybatisplus.extension.service.IService;

/**
 * <p>
 * 朋友圈点赞记录 服务类
 * </p>
 *
 * @author dream
 * @since 2026-08-12
 */
public interface IMomentsLikeService extends IService<MomentsLike> {

    /**
     * 点赞/取消点赞（切换）
     *
     * @param postId 动态ID
     * @param userId 用户ID
     */
    void toggleLike(Integer postId, String userId);

    /**
     * 查询用户是否已点赞某动态
     *
     * @param postId 动态ID
     * @param userId 用户ID
     * @return 是否已点赞
     */
    boolean hasLiked(Integer postId, String userId);
}
