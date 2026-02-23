package code.dream.zchat.service;

import code.dream.zchat.entity.po.UserContactApply;
import code.dream.zchat.entity.req.contact.ApplyListReq;
import code.dream.zchat.entity.res.common.PageRes;
import code.dream.zchat.entity.res.contact.ContactApplyRes;
import com.baomidou.mybatisplus.extension.service.IService;

/**
 * <p>
 * 联系人申请 服务类
 * </p>
 *
 * @author dream
 * @since 2026-02-13
 */
public interface IUserContactApplyService extends IService<UserContactApply> {
    PageRes<ContactApplyRes> getApplyList(ApplyListReq applyListReq);
}
