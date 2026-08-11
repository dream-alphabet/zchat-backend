package code.dream.zchat.service;

import code.dream.zchat.entity.po.MomentsPost;
import code.dream.zchat.entity.req.moments.PublishMomentsReq;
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
}
