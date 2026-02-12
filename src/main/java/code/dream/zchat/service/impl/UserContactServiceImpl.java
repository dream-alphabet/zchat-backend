package code.dream.zchat.service.impl;

import code.dream.zchat.entity.enums.UserContactStatusEnum;
import code.dream.zchat.entity.enums.UserContactTypeEnum;
import code.dream.zchat.entity.po.Group;
import code.dream.zchat.entity.po.User;
import code.dream.zchat.entity.po.UserContact;
import code.dream.zchat.entity.res.contact.ContactInfoRes;
import code.dream.zchat.mapper.GroupMapper;
import code.dream.zchat.mapper.UserContactMapper;
import code.dream.zchat.mapper.UserMapper;
import code.dream.zchat.service.IUserContactService;
import code.dream.zchat.utils.UserContextUtils;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * <p>
 * 联系人 服务实现类
 * </p>
 *
 * @author dream
 * @since 2026-02-11
 */
@Service
@RequiredArgsConstructor
public class UserContactServiceImpl extends ServiceImpl<UserContactMapper, UserContact> implements IUserContactService {
    private final UserMapper userMapper;
    private final GroupMapper groupMapper;
    private final UserContactMapper userContactMapper;

    @Override
    public boolean searchExist(String keyword) {
        // 查询是否有用户
        User user = userMapper.findByEmailOrUserId(keyword);
        // 查询到用户
        if (user != null) {
            return true;
        }
        Group group = groupMapper.selectById(keyword);
        return group != null;
    }

    @Override
    public ContactInfoRes getContactInfo(String contactId) {
        User user = userMapper.selectById(contactId);
        if (user != null) {
            return getUserContactInfo(user);
        }
        Group group = groupMapper.selectById(contactId);
        if (group != null) {
            return getGroupContactInfo(group);
        }
        return null;
    }

    private ContactInfoRes getUserContactInfo(User contact) {
        ContactInfoRes contactInfoRes = new ContactInfoRes();
        contactInfoRes.setContactId(contact.getUserId());
        contactInfoRes.setContactType(UserContactTypeEnum.USER.getType());
        contactInfoRes.setContactName(contact.getNickname());
        contactInfoRes.setContactStatus(UserContactStatusEnum.NOT_FRIEND.getStatus());
        User currUser = UserContextUtils.getUser();
        // 查询的不是当前用户
        if (!currUser.getUserId().equals(contact.getUserId())) {
            UserContact userContact = userContactMapper.findByUserIdAndContactId(currUser.getUserId(), contact.getUserId());
            if (userContact != null) {
                contactInfoRes.setContactStatus(userContact.getStatus());
            }
        }
        return contactInfoRes;
    }

    private ContactInfoRes getGroupContactInfo(Group group) {
        ContactInfoRes contactInfoRes = new ContactInfoRes();
        contactInfoRes.setContactId(group.getGroupId());
        contactInfoRes.setContactType(UserContactTypeEnum.GROUP.getType());
        contactInfoRes.setContactName(group.getGroupName());
        contactInfoRes.setContactStatus(UserContactStatusEnum.NOT_FRIEND.getStatus());
        User currUser = UserContextUtils.getUser();
        UserContact userContact = userContactMapper.findByUserIdAndContactId(currUser.getUserId(), group.getGroupId());
        if (userContact != null) {
            contactInfoRes.setContactStatus(userContact.getStatus());
        }
        return contactInfoRes;
    }
}
