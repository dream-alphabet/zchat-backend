package code.dream.zchat.service;

import code.dream.zchat.entity.po.UserContact;
import code.dream.zchat.entity.req.contact.HandleApplyReq;
import code.dream.zchat.entity.req.contact.SearchContactReq;
import code.dream.zchat.entity.req.contact.SendApplyReq;
import code.dream.zchat.entity.req.contact.UpdateContactSettingReq;
import code.dream.zchat.entity.res.contact.ContactInfoRes;
import code.dream.zchat.entity.res.contact.UserContactRes;
import com.baomidou.mybatisplus.extension.service.IService;

import java.util.List;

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

    Integer sendApply(SendApplyReq sendApplyReq);

    void handleApply(HandleApplyReq handleApplyReq);

    List<UserContactRes> getContactList(Integer contactType);

    List<UserContactRes> searchContact(SearchContactReq searchContactReq);

    void delContact(String contactId, Integer contactType);

    void addRobotContact(String userId);

    void updateSetting(UpdateContactSettingReq updateContactSettingReq);

    void blockContact(String contactId);

    void unblockContact(String contactId);

    List<UserContactRes> getBlacklist();
}
