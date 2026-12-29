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
    boolean toggleLike(Integer postId, String userId);
}
