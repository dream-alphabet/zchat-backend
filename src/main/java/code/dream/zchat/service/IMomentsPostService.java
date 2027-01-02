package code.dream.zchat.service;

import code.dream.zchat.entity.po.MomentsPost;
import code.dream.zchat.entity.req.moments.PublishMomentsReq;
import code.dream.zchat.entity.req.moments.UpdateBackgroundReq;
import code.dream.zchat.entity.res.common.PageRes;
import code.dream.zchat.entity.res.moments.MomentsPostRes;
import code.dream.zchat.entity.res.moments.MomentsTimelineRes;
import com.baomidou.mybatisplus.extension.service.IService;

/**
 * <p>
 * 朋友圈动态表 服务类
 * </p>
 *
 * @author dream
 * @since 2026-08-11
 */
public interface IMomentsPostService extends IService<MomentsPost> {
    MomentsPostRes publish(PublishMomentsReq req);

    PageRes<MomentsTimelineRes> getTimeline(int page, int pageSize);

    /**
     * 获取指定用户的动态列表（含可见性过滤）
     *
     * @param targetUserId 目标用户ID
     * @param page         页码
     * @param pageSize     每页条数
     */
    PageRes<MomentsTimelineRes> getUserTimeline(String targetUserId, int page, int pageSize);

    /**
     * 更新朋友圈背景
     *
     * @param req 背景图片
     */
    void updateBackground(UpdateBackgroundReq req);

    /**
     * 删除自己发布的朋友圈动态（软删并清理媒体、点赞、评论）
     */
    void deletePost(Integer postId, String userId);
}
