package code.dream.zchat.service.impl;

import code.dream.zchat.entity.enums.UserContactApplyStatusEnum;
import code.dream.zchat.entity.enums.UserContactStatusEnum;
import code.dream.zchat.entity.enums.UserContactTypeEnum;
import code.dream.zchat.entity.po.Group;
import code.dream.zchat.entity.po.User;
import code.dream.zchat.entity.po.UserContact;
import code.dream.zchat.entity.po.UserContactApply;
import code.dream.zchat.entity.req.contact.HandleApplyReq;
import code.dream.zchat.entity.req.contact.SendApplyReq;
import code.dream.zchat.entity.res.contact.ContactInfoRes;
import code.dream.zchat.exception.AppException;
import code.dream.zchat.mapper.GroupMapper;
import code.dream.zchat.mapper.UserContactApplyMapper;
import code.dream.zchat.mapper.UserContactMapper;
import code.dream.zchat.mapper.UserMapper;
import code.dream.zchat.service.IUserContactService;
import code.dream.zchat.utils.UserContextUtils;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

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
    private final UserContactApplyMapper userContactApplyMapper;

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

    @Override
    public void sendApply(SendApplyReq sendApplyReq) {
        // 当前用户
        User currUser = UserContextUtils.getUser();
        String currUserId = currUser.getUserId();
        // 联系人id
        String contactId = sendApplyReq.getContactId();
        // 校验联系人类型
        UserContactTypeEnum contactTypeEnum = UserContactTypeEnum.getByPrefix(contactId);
        if (contactTypeEnum == null) {
            throw new AppException("联系人类型无效");
        }
        // 不能和自己添加好友
        if (currUserId.equals(contactId)) {
            throw new AppException("不能和自己添加好友");
        }
        // 查询是否已经为好友
        UserContact userContact = userContactMapper.findByUserIdAndContactId(currUserId, contactId);
        if (userContact != null && UserContactStatusEnum.FRIEND.getStatus().equals(userContact.getStatus())) {
            throw new AppException("已经添加为好友");
        }
        // 是否已经拉黑
        if (userContact != null && UserContactStatusEnum.BLOCK.getStatus().equals(userContact.getStatus())) {
            throw new AppException("您已将该用户拉黑");
        }
        if (userContact != null && UserContactStatusEnum.BE_BLOCKED.getStatus().equals(userContact.getStatus())) {
            throw new AppException("您已被该用户拉黑");
        }
        // TODO 如果已经发送过申请，更新信息而不是新增记录
        // TODO 如果联系人的加入类型是直接添加，直接添加为联系人
        Long sendTime = System.currentTimeMillis();
        // 发送添加申请
        UserContactApply apply = new UserContactApply();
        apply.setApplyUserId(currUserId);
        // TODO 如果联系人是群聊，接收用户id应该是群主
        apply.setReceiveUserId(contactId);
        apply.setContactId(contactId);
        apply.setContactType(contactTypeEnum.getType());
        apply.setApplyInfo(sendApplyReq.getApplyInfo());
        apply.setApplyTime(sendTime);
        userContactApplyMapper.insert(apply);
        // TODO ws发送申请消息
    }

    @Override
    @Transactional
    public void handleApply(HandleApplyReq handleApplyReq) {
        // 参数校验
        Integer status = handleApplyReq.getStatus();
        UserContactApplyStatusEnum statusEnum = UserContactApplyStatusEnum.findByStatus(status);
        if (statusEnum == null || UserContactApplyStatusEnum.WAIT_HANDLE.getStatus().equals(status)) {
            throw new AppException("处理状态异常");
        }
        Integer applyId = handleApplyReq.getApplyId();
        UserContactApply apply = userContactApplyMapper.selectById(applyId);
        if (apply == null) {
            throw new AppException("申请不存在");
        }
        // 如果申请不是待处理状态
        if (!UserContactApplyStatusEnum.WAIT_HANDLE.getStatus().equals(apply.getStatus())) {
            throw new AppException("申请已被处理");
        }
        // 当前用户
        User user = UserContextUtils.getUser();
        // 如果申请接收方不是当前用户
        if (!user.getUserId().equals(apply.getReceiveUserId())) {
            throw new AppException("您无权处理该申请");
        }
        long now = System.currentTimeMillis();
        // 更新状态
        LambdaUpdateWrapper<UserContactApply> updateWrapper = new LambdaUpdateWrapper<>();
        updateWrapper.set(UserContactApply::getStatus, status);
        updateWrapper.set(UserContactApply::getHandleTime, now);
        updateWrapper.eq(UserContactApply::getApplyId, applyId);
        userContactApplyMapper.update(updateWrapper);
        // 如果是同意申请，添加联系人关系
        if (UserContactApplyStatusEnum.AGREE.getStatus().equals(status)) {
            Integer contactType = apply.getContactType();
            String applyUserId = apply.getApplyUserId();
            String contactId = apply.getContactId();
            UserContact userContact = new UserContact();
            userContact.setUserId(applyUserId);
            userContact.setContactId(contactId);
            userContact.setContactType(contactType);
            userContact.setStatus(UserContactStatusEnum.FRIEND.getStatus());
            userContact.setCreateTime(now);
            userContact.setUpdateTime(now);
            if (updateStatus(userContact) <= 0) {
                userContactMapper.insert(userContact);
            }
            // 如果是好友类型，则两边都需要添加联系人
            if (UserContactTypeEnum.USER.getType().equals(contactType)) {
                userContact = new UserContact();
                userContact.setUserId(contactId);
                userContact.setContactId(applyUserId);
                userContact.setContactType(contactType);
                userContact.setStatus(UserContactStatusEnum.FRIEND.getStatus());
                userContact.setCreateTime(now);
                userContact.setUpdateTime(now);
                if (updateStatus(userContact) <= 0) {
                    userContactMapper.insert(userContact);
                }
            }
            // TODO 向申请发送方发送申请通过消息
            // TODO 添加联系人，发送打招呼消息
        }
    }

    // 更新联系人状态
    private int updateStatus(UserContact userContact) {
        LambdaUpdateWrapper<UserContact> updateWrapper = new LambdaUpdateWrapper<>();
        updateWrapper.set(UserContact::getStatus, userContact.getStatus());
        updateWrapper.set(UserContact::getUpdateTime, userContact.getUpdateTime());
        updateWrapper.eq(UserContact::getUserId, userContact.getUserId());
        updateWrapper.eq(UserContact::getContactId, userContact.getContactId());
        return userContactMapper.update(updateWrapper);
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
