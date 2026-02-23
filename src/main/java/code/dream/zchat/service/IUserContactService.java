package code.dream.zchat.service;

import code.dream.zchat.entity.po.UserContact;
import code.dream.zchat.entity.req.contact.HandleApplyReq;
import code.dream.zchat.entity.req.contact.SendApplyReq;
import code.dream.zchat.entity.res.contact.ContactInfoRes;
import com.baomidou.mybatisplus.extension.service.IService;

/**
 * <p>
 * 联系人 服务类
 * </p>
 *
 * @author dream
 * @since 2026-02-11
 */
public interface IUserContactService extends IService<UserContact> {
    boolean searchExist(String keyword);

    ContactInfoRes getContactInfo(String contactId);

    void sendApply(SendApplyReq sendApplyReq);

    void handleApply(HandleApplyReq handleApplyReq);
}
