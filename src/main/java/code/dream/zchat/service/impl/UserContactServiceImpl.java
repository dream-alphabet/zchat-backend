package code.dream.zchat.service.impl;

import code.dream.zchat.entity.enums.*;
import code.dream.zchat.entity.po.*;
import code.dream.zchat.entity.req.chat.SendMsgReq;
import code.dream.zchat.entity.req.contact.HandleApplyReq;
import code.dream.zchat.entity.req.contact.SearchContactReq;
import code.dream.zchat.entity.req.contact.SendApplyReq;
import code.dream.zchat.entity.req.contact.UpdateContactSettingReq;
import code.dream.zchat.controller.FileController;
import code.dream.zchat.entity.res.contact.ContactApplyRes;
import code.dream.zchat.entity.res.contact.ContactInfoRes;
import code.dream.zchat.entity.res.contact.UserContactRes;
import code.dream.zchat.exception.AppException;
import code.dream.zchat.mapper.*;
import code.dream.zchat.service.IChatSessionService;
import code.dream.zchat.service.IUserContactService;
import code.dream.zchat.service.GroupRoleGuard;
import code.dream.zchat.utils.StringTools;
import code.dream.zchat.utils.TransactionUtils;
import code.dream.zchat.utils.UserContextUtils;
import code.dream.zchat.websocket.utils.ChannelContextUtils;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import static code.dream.zchat.constants.Constants.ROBOT_GREETING;
import static code.dream.zchat.constants.Constants.ROBOT_NICKNAME;
import static code.dream.zchat.constants.Constants.ROBOT_PERSON_DESC;
import static code.dream.zchat.constants.Constants.ROBOT_USER_ID;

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
    private final ChatSessionMapper chatSessionMapper;
    private final ChatSessionUserMapper chatSessionUserMapper;
    private final ChannelContextUtils channelContextUtils;
    private final IChatSessionService chatSessionService;
    private final GroupRoleGuard groupRoleGuard;

    @Override
    public boolean searchExist(String keyword) {
        // 查询是否有用户
        User user = userMapper.findByEmailOrUserId(keyword);
        // 查询到用户
        if (user != null) {
            return true;
        }
        Group group = groupMapper.selectById(keyword);
        // 群聊存在并且状态为正常
        return group != null && GroupStatusEnum.NORMAL.getStatus().equals(group.getStatus());
    }

    @Override
    public ContactInfoRes getContactInfo(String contactId) {
        // 机器人用户没有数据库记录，返回固定信息
        if (ROBOT_USER_ID.equals(contactId)) {
            return getRobotContactInfo();
        }
        // 支持按 userId 或邮箱查找用户（搜索页允许输入邮箱）
        User user = userMapper.findByEmailOrUserId(contactId);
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
    @Transactional
    public Integer sendApply(SendApplyReq sendApplyReq) {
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
        // 好友申请才能设置备注和权限，群聊申请忽略（进群没有权限一说）
        boolean isUserApply = contactTypeEnum == UserContactTypeEnum.USER;
        if (!isUserApply) {
            sendApplyReq.setApplyRemark(null);
            sendApplyReq.setApplyPermission(null);
        }
        // 校验权限值合法
        Integer applyPermission = sendApplyReq.getApplyPermission();
        if (isUserApply && applyPermission != null && ContactPermissionEnum.getByPermission(applyPermission) == null) {
            throw new AppException("朋友圈权限无效");
        }
        // 查询是否已经为好友
        checkApplyContactStatus(userContactMapper.findByUserIdAndContactId(currUserId, contactId));
        // 如果联系人的加入类型是直接添加，直接添加为联系人
        Group targetGroup = null;
        if (contactTypeEnum == UserContactTypeEnum.USER) {
            User contact = userMapper.selectById(contactId);
            if (contact == null) {
                throw new AppException("用户不存在");
            }
            if (JoinTypeEnum.DIRECT_ADD.getType().equals(contact.getJoinType())) {
                // 直接添加也要保留申请时填写的备注和朋友圈权限
                addContact(currUserId, contactId, contactTypeEnum.getType(),
                        sendApplyReq.getApplyRemark(), applyPermission, null, null);
                return JoinTypeEnum.DIRECT_ADD.getType();
            }
        } else if (contactTypeEnum == UserContactTypeEnum.GROUP) {
            // 锁群行再判断状态，和 dissolve 串行，避免向已解散的群加人或留下申请
            targetGroup = groupMapper.selectByIdForUpdate(contactId);
            if (targetGroup == null) {
                throw new AppException("群聊不存在");
            }
            if (GroupStatusEnum.DISSOLVE.getStatus().equals(targetGroup.getStatus())) {
                throw new AppException("群聊已解散");
            }
            // 锁群后用当前读复查成员状态，避免并发同意入群后仍插入重复申请
            checkApplyContactStatus(userContactMapper.findByUserIdAndContactIdForUpdate(currUserId, contactId));
            if (JoinTypeEnum.DIRECT_ADD.getType().equals(targetGroup.getJoinType())) {
                addContact(currUserId, contactId, contactTypeEnum.getType(), null, null, null, null);
                return JoinTypeEnum.DIRECT_ADD.getType();
            }
        }
        Long sendTime = System.currentTimeMillis();
        UserContactApply existApply;
        if (contactTypeEnum == UserContactTypeEnum.GROUP) {
            // 群申请持有群锁，用当前读查看被管理员并发处理过的旧申请，避免按旧快照漏推或重复推送
            existApply = userContactApplyMapper.selectByApplyUserAndContactForUpdate(currUserId, contactId);
        } else {
            LambdaQueryWrapper<UserContactApply> queryWrapper = new LambdaQueryWrapper<>();
            queryWrapper.eq(UserContactApply::getContactId, contactId);
            queryWrapper.eq(UserContactApply::getApplyUserId, currUserId);
            existApply = userContactApplyMapper.selectOne(queryWrapper);
        }
        // 如果已经发送过申请，更新信息而不是新增记录
        if (existApply != null) {
            updateExistingApply(existApply, sendApplyReq, sendTime, targetGroup);
        } else {
            // 新增申请
            UserContactApply apply = new UserContactApply();
            apply.setApplyUserId(currUserId);
            // 如果联系人是群聊，接收用户id应该是群主
            if (contactTypeEnum == UserContactTypeEnum.GROUP) {
                apply.setReceiveUserId(targetGroup.getGroupOwnerId());
            } else if (contactTypeEnum == UserContactTypeEnum.USER) {
                apply.setReceiveUserId(contactId);
            }
            apply.setContactId(contactId);
            apply.setContactType(contactTypeEnum.getType());
            apply.setApplyInfo(sendApplyReq.getApplyInfo());
            apply.setApplyRemark(sendApplyReq.getApplyRemark());
            apply.setApplyPermission(sendApplyReq.getApplyPermission());
            apply.setApplyTime(sendTime);
            try {
                userContactApplyMapper.insert(apply);
                // 事务提交后再向接收方发送申请消息
                ContactApplyRes applyRes = userContactApplyMapper.getContactApplyById(apply.getApplyId());
                List<String> receivers = resolveApplyReceivers(applyRes, targetGroup);
                TransactionUtils.afterCommit(() -> channelContextUtils.sendContactApply(applyRes, receivers));
            } catch (org.springframework.dao.DuplicateKeyException e) {
                // 并发重复申请：唯一索引兜底，改为更新已有记录
                // RR 事务快照下普通查询看不到并发提交行，必须用当前读
                UserContactApply concurrent = userContactApplyMapper
                        .selectByApplyUserAndContactForUpdate(currUserId, contactId);
                if (concurrent == null) {
                    throw e;
                }
                updateExistingApply(concurrent, sendApplyReq, sendTime, targetGroup);
            }
        }
        return JoinTypeEnum.NEED_CHECK.getType();
    }

    private void checkApplyContactStatus(UserContact userContact) {
        if (userContact != null && UserContactStatusEnum.FRIEND.getStatus().equals(userContact.getStatus())) {
            throw new AppException("已经添加为好友");
        }
        if (userContact != null && UserContactStatusEnum.BLOCK.getStatus().equals(userContact.getStatus())) {
            throw new AppException("您已将该用户拉黑");
        }
        if (userContact != null && UserContactStatusEnum.BE_BLOCKED.getStatus().equals(userContact.getStatus())) {
            throw new AppException("您已被该用户拉黑");
        }
    }

    // 已存在申请时重新置为待处理并更新申请信息
    private void updateExistingApply(UserContactApply existApply, SendApplyReq sendApplyReq, long sendTime, Group targetGroup) {
        LambdaUpdateWrapper<UserContactApply> updateWrapper = new LambdaUpdateWrapper<>();
        // 修改状态为待处理
        updateWrapper.set(UserContactApply::getStatus, UserContactApplyStatusEnum.WAIT_HANDLE.getStatus());
        // 更新申请信息
        updateWrapper.set(UserContactApply::getApplyInfo, sendApplyReq.getApplyInfo());
        updateWrapper.set(UserContactApply::getApplyRemark, sendApplyReq.getApplyRemark());
        updateWrapper.set(UserContactApply::getApplyPermission, sendApplyReq.getApplyPermission());
        updateWrapper.set(UserContactApply::getApplyTime, sendTime);
        updateWrapper.set(UserContactApply::getHandleTime, null);
        updateWrapper.eq(UserContactApply::getApplyId, existApply.getApplyId());
        userContactApplyMapper.update(updateWrapper);
        // 向接收方发送申请消息(只有在之前的申请已经被处理的情况下)
        if (!UserContactApplyStatusEnum.WAIT_HANDLE.getStatus().equals(existApply.getStatus())) {
            ContactApplyRes applyRes = userContactApplyMapper.getContactApplyById(existApply.getApplyId());
            List<String> receivers = resolveApplyReceivers(applyRes, targetGroup);
            TransactionUtils.afterCommit(() -> channelContextUtils.sendContactApply(applyRes, receivers));
        }
    }

    // 群申请发给当前群主和所有有效管理员；好友申请只发给接收人
    private List<String> resolveApplyReceivers(ContactApplyRes applyRes, Group targetGroup) {
        if (UserContactTypeEnum.GROUP.getType().equals(applyRes.getContactType())) {
            Set<String> receivers = new LinkedHashSet<>();
            if (targetGroup != null && !StringTools.isEmpty(targetGroup.getGroupOwnerId())) {
                receivers.add(targetGroup.getGroupOwnerId());
            }
            if (!StringTools.isEmpty(applyRes.getContactId())) {
                receivers.addAll(groupRoleGuard.listAdminIdsForShare(applyRes.getContactId()));
            }
            return new ArrayList<>(receivers);
        }
        if (StringTools.isEmpty(applyRes.getReceiveUserId())) {
            return List.of();
        }
        return List.of(applyRes.getReceiveUserId());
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
        long now = System.currentTimeMillis();
        // 好友申请才能设置备注和权限，群聊申请忽略
        boolean isUserApply = Objects.equals(apply.getContactType(), UserContactTypeEnum.USER.getType());
        if (!isUserApply) {
            handleApplyReq.setHandleRemark(null);
            handleApplyReq.setHandlePermission(null);
        }
        // 校验权限值合法
        Integer handlePermission = handleApplyReq.getHandlePermission();
        if (isUserApply && handlePermission != null && ContactPermissionEnum.getByPermission(handlePermission) == null) {
            throw new AppException("朋友圈权限无效");
        }
        boolean isGroupApply = Objects.equals(apply.getContactType(), UserContactTypeEnum.GROUP.getType());
        // 群申请按当前群角色鉴权；先锁群行并确认群未解散，与解散/转让/任免串行（锁顺序固定为 group -> apply）
        if (isGroupApply) {
            Group group = groupMapper.selectByIdForUpdate(apply.getContactId());
            if (group == null || !GroupStatusEnum.NORMAL.getStatus().equals(group.getStatus())) {
                throw new AppException("群聊已解散");
            }
            String currUserId = user.getUserId();
            if (!groupRoleGuard.isOwner(group, currUserId)
                    && !groupRoleGuard.isAdminForShare(apply.getContactId(), currUserId)) {
                throw new AppException("您无权处理该申请");
            }
        } else if (!user.getUserId().equals(apply.getReceiveUserId())) {
            throw new AppException("您无权处理该申请");
        }
        // 更新状态
        LambdaUpdateWrapper<UserContactApply> updateWrapper = new LambdaUpdateWrapper<>();
        updateWrapper.set(UserContactApply::getStatus, status);
        updateWrapper.set(UserContactApply::getHandleTime, now);
        updateWrapper.set(UserContactApply::getHandleRemark, handleApplyReq.getHandleRemark());
        updateWrapper.set(UserContactApply::getHandlePermission, handleApplyReq.getHandlePermission());
        updateWrapper.eq(UserContactApply::getApplyId, applyId);
        // 条件更新：只有仍为待处理状态才会更新成功，防止并发双击重复同意
        updateWrapper.eq(UserContactApply::getStatus, UserContactApplyStatusEnum.WAIT_HANDLE.getStatus());
        if (userContactApplyMapper.update(updateWrapper) == 0) {
            throw new AppException("申请已被处理");
        }
        // 如果是同意申请，添加联系人关系
        if (UserContactApplyStatusEnum.AGREE.getStatus().equals(status)) {
            Integer contactType = apply.getContactType();
            String applyUserId = apply.getApplyUserId();
            String contactId = apply.getContactId();
            addContact(applyUserId, contactId, contactType, apply.getApplyRemark(), apply.getApplyPermission(),
                    handleApplyReq.getHandleRemark(), handleApplyReq.getHandlePermission());
        }
    }

    @Override
    public List<UserContactRes> getContactList(Integer contactType) {
        // 参数校验
        UserContactTypeEnum typeEnum = UserContactTypeEnum.getByType(contactType);
        if (typeEnum == null) {
            throw new AppException("联系人类型无效");
        }
        // 当前用户
        User user = UserContextUtils.getUser();
        return userContactMapper.getUserContactList(user.getUserId(), contactType);
    }

    @Override
    public List<UserContactRes> searchContact(SearchContactReq searchContactReq) {
        // 当前用户id
        String userId = UserContextUtils.getUser().getUserId();
        // 搜索关键词
        String keywords = searchContactReq.getKeywords();
        // 要搜索的联系人类型
        Integer contactType = searchContactReq.getContactType();
        if (contactType != null && UserContactTypeEnum.getByType(contactType) == null) {
            throw new AppException("联系人类型无效");
        }
        return userContactMapper.searchContact(userId, keywords, contactType);
    }

    @Override
    @Transactional
    public void delContact(String contactId, Integer contactType) {
        UserContactTypeEnum contactTypeEnum = UserContactTypeEnum.getByType(contactType);
        if (contactTypeEnum == null) {
            throw new AppException("联系人类型无效");
        }
        // 不能删除机器人
        if (ROBOT_USER_ID.equals(contactId)) {
            throw new AppException("不能删除机器人");
        }
        String userId = UserContextUtils.getUser().getUserId();
        if (contactTypeEnum == UserContactTypeEnum.GROUP) {
            Group group = groupMapper.selectByIdForUpdate(contactId);
            UserContact userContact = userContactMapper.findByUserIdAndContactIdForUpdate(userId, contactId);
            boolean friend = userContact != null
                    && UserContactStatusEnum.FRIEND.getStatus().equals(userContact.getStatus());
            if (!friend) {
                throw new AppException("你和对方并不是好友");
            }
            if (!contactTypeEnum.getType().equals(userContact.getContactType())) {
                throw new AppException("联系人类型无效");
            }
            if (group != null && userId.equals(group.getGroupOwnerId())
                    && GroupStatusEnum.NORMAL.getStatus().equals(group.getStatus())) {
                throw new AppException("请先解散群聊");
            }
            groupRoleGuard.deleteAdmin(contactId, userId);
            userContactMapper.updateUserContactStatus(userId, contactId, UserContactStatusEnum.DELETE.getStatus());
            TransactionUtils.afterCommit(() -> FileController.evictUser(userId));
            chatSessionUserMapper.deleteSessionUser(userId, contactId);
            TransactionUtils.afterCommit(() -> {
                channelContextUtils.removeFromGroup(userId, contactId);
                channelContextUtils.sendDeleteContact(userId, contactId, contactType);
            });
            return;
        }
        UserContact userContact = userContactMapper.findByUserIdAndContactId(userId, contactId);
        boolean friend = userContact != null
                && UserContactStatusEnum.FRIEND.getStatus().equals(userContact.getStatus());
        // 被对方删除后仍可移除自己的只读历史会话（只清自己视角，不反向覆盖对方状态）
        boolean historyOnly = userContact != null
                && UserContactStatusEnum.BE_DELETED.getStatus().equals(userContact.getStatus())
                && contactTypeEnum == UserContactTypeEnum.USER;
        if (!friend && !historyOnly) {
            throw new AppException("你和对方并不是好友");
        }
        // 校验类型与联系人真实类型一致，防止好友/群类型错配导致只删单边或退群后仍收推送
        if (!contactTypeEnum.getType().equals(userContact.getContactType())) {
            throw new AppException("联系人类型无效");
        }
        userContactMapper.updateUserContactStatus(userId, contactId, UserContactStatusEnum.DELETE.getStatus());
        // 权限已变化，事务提交后清理双方的文件鉴权缓存（避免 10 秒内仍可访问对方媒体）
        TransactionUtils.afterCommit(() -> FileController.evictUser(userId));
        if (contactTypeEnum == UserContactTypeEnum.USER) {
            // 单方删除好友：只清空删除方视角并隐藏其会话入口，保留对方历史消息和文件
            long clearTime = System.currentTimeMillis();
            chatSessionUserMapper.clearSessionUser(userId, contactId, clearTime);
            if (friend) {
                userContactMapper.updateUserContactStatus(contactId, userId, UserContactStatusEnum.BE_DELETED.getStatus());
                TransactionUtils.afterCommit(() -> FileController.evictUser(contactId));
            }
            // 只通知删除方自己清理本地联系人和会话；对方仍保留历史聊天记录
            TransactionUtils.afterCommit(() -> channelContextUtils.sendDeleteContact(userId, contactId, contactType));
        }
    }

    @Override
    public void updateSetting(UpdateContactSettingReq updateContactSettingReq) {
        String currUserId = UserContextUtils.getUser().getUserId();
        String contactId = updateContactSettingReq.getContactId();
        // 查询联系人
        UserContact userContact = userContactMapper.findByUserIdAndContactId(currUserId, contactId);
        if (userContact == null || !UserContactStatusEnum.isFriendOrBlocked(userContact.getStatus())) {
            throw new AppException("你与对方不是好友");
        }
        String remark = updateContactSettingReq.getRemark();
        String groupNickname = updateContactSettingReq.getGroupNickname();
        Integer disturb = updateContactSettingReq.getDisturb();
        Integer permission = updateContactSettingReq.getPermission();
        Integer isTop = updateContactSettingReq.getIsTop();
        // 好友和群聊都支持消息免打扰
        if (disturb != null && DisturbStatusEnum.getByStatus(disturb) == null) {
            throw new AppException("免打扰状态无效");
        }
        // 会话置顶（好友和群聊通用）
        if (isTop != null && isTop != 0 && isTop != 1) {
            throw new AppException("置顶状态无效");
        }
        // 朋友圈权限仅好友有效，群聊忽略
        if (UserContactTypeEnum.GROUP.getType().equals(userContact.getContactType())) {
            permission = null;
        } else if (permission != null && ContactPermissionEnum.getByPermission(permission) == null) {
            throw new AppException("朋友圈权限无效");
        }
        LambdaUpdateWrapper<UserContact> updateWrapper = new LambdaUpdateWrapper<>();
        // 备注传空字符串表示清空，null 表示本次不修改
        if (remark != null) {
            updateWrapper.set(UserContact::getRemark, StringTools.isEmpty(remark) ? null : remark);
        }
        // 群昵称：null 表示本次不修改，空字符串表示清空
        if (UserContactTypeEnum.GROUP.getType().equals(userContact.getContactType())
                && groupNickname != null) {
            updateWrapper.set(UserContact::getGroupNickname,
                    StringTools.isEmpty(groupNickname) ? null : groupNickname);
        }
        // 消息免打扰（好友和群聊通用）
        if (disturb != null) {
            updateWrapper.set(UserContact::getDisturb, disturb);
        }
        // 朋友圈权限（仅好友）
        if (permission != null) {
            updateWrapper.set(UserContact::getPermission, permission);
        }
        // 会话置顶（好友和群聊通用）
        if (isTop != null) {
            updateWrapper.set(UserContact::getIsTop, isTop);
        }
        updateWrapper.set(UserContact::getUpdateTime, System.currentTimeMillis());
        updateWrapper.eq(UserContact::getUserId, currUserId);
        updateWrapper.eq(UserContact::getContactId, contactId);
        update(updateWrapper);
        // 朋友圈权限变化后清理对方的文件鉴权缓存，避免 10 秒内仍能访问旧权限媒体
        if (permission != null) {
            TransactionUtils.afterCommit(() -> FileController.evictUser(contactId));
        }
    }

    @Override
    @Transactional
    public void blockContact(String contactId) {
        if (ROBOT_USER_ID.equals(contactId)) {
            throw new AppException("不能拉黑机器人");
        }
        if (UserContactTypeEnum.getByPrefix(contactId) != UserContactTypeEnum.USER) {
            throw new AppException("只能拉黑好友");
        }
        String userId = UserContextUtils.getUser().getUserId();
        if (userId.equals(contactId)) {
            throw new AppException("不能拉黑自己");
        }
        if (userMapper.selectById(contactId) == null) {
            throw new AppException("用户不存在");
        }
        ContactPair pair = lockContactPair(userId, contactId);
        UserContact mine = pair.mine();
        UserContact reverse = pair.reverse();
        if (mine == null || !UserContactTypeEnum.USER.getType().equals(mine.getContactType())) {
            throw new AppException("只能拉黑好友");
        }
        if (UserContactStatusEnum.BLOCK.getStatus().equals(mine.getStatus())) {
            throw new AppException("你已将对方拉黑");
        }
        if (UserContactStatusEnum.BE_BLOCKED.getStatus().equals(mine.getStatus())) {
            throw new AppException("对方已将你拉黑");
        }
        if (!UserContactStatusEnum.FRIEND.getStatus().equals(mine.getStatus()) || reverse == null
                || !UserContactStatusEnum.FRIEND.getStatus().equals(reverse.getStatus())) {
            throw new AppException("只能拉黑好友");
        }
        userContactMapper.updateUserContactStatus(userId, contactId, UserContactStatusEnum.BLOCK.getStatus());
        userContactMapper.updateUserContactStatus(contactId, userId, UserContactStatusEnum.BE_BLOCKED.getStatus());
        // 拉黑后朋友圈/背景的媒体鉴权立即变化，清掉双方缓存
        TransactionUtils.afterCommit(() -> {
            FileController.evictUser(userId);
            FileController.evictUser(contactId);
            channelContextUtils.sendContactStatusUpdate(userId, contactId, UserContactStatusEnum.BLOCK.getStatus());
            channelContextUtils.sendContactStatusUpdate(contactId, userId, UserContactStatusEnum.BE_BLOCKED.getStatus());
            chatSessionService.endActiveCallOnBlock(userId, contactId);
        });
    }

    @Override
    @Transactional
    public void unblockContact(String contactId) {
        if (UserContactTypeEnum.getByPrefix(contactId) != UserContactTypeEnum.USER) {
            throw new AppException("你尚未拉黑对方");
        }
        String userId = UserContextUtils.getUser().getUserId();
        ContactPair pair = lockContactPair(userId, contactId);
        UserContact mine = pair.mine();
        UserContact reverse = pair.reverse();
        if (mine == null || !UserContactStatusEnum.BLOCK.getStatus().equals(mine.getStatus())) {
            throw new AppException("你尚未拉黑对方");
        }
        if (reverse == null || !UserContactStatusEnum.BE_BLOCKED.getStatus().equals(reverse.getStatus())) {
            throw new AppException("好友关系已变更，无法解除黑名单");
        }
        userContactMapper.updateUserContactStatus(userId, contactId, UserContactStatusEnum.FRIEND.getStatus());
        userContactMapper.updateUserContactStatus(contactId, userId, UserContactStatusEnum.FRIEND.getStatus());
        TransactionUtils.afterCommit(() -> {
            FileController.evictUser(userId);
            FileController.evictUser(contactId);
            channelContextUtils.sendContactStatusUpdate(userId, contactId, UserContactStatusEnum.FRIEND.getStatus());
            channelContextUtils.sendContactStatusUpdate(contactId, userId, UserContactStatusEnum.FRIEND.getStatus());
        });
    }

    @Override
    public List<UserContactRes> getBlacklist() {
        return userContactMapper.getBlockedUserList(UserContextUtils.getUser().getUserId());
    }

    // 按 userId 字典序锁定两行，避免双方同时操作时互相等待
    private ContactPair lockContactPair(String userId, String contactId) {
        if (userId.compareTo(contactId) < 0) {
            UserContact mine = userContactMapper.findByUserIdAndContactIdForUpdate(userId, contactId);
            UserContact reverse = userContactMapper.findByUserIdAndContactIdForUpdate(contactId, userId);
            return new ContactPair(mine, reverse);
        }
        UserContact reverse = userContactMapper.findByUserIdAndContactIdForUpdate(contactId, userId);
        UserContact mine = userContactMapper.findByUserIdAndContactIdForUpdate(userId, contactId);
        return new ContactPair(mine, reverse);
    }

    private record ContactPair(UserContact mine, UserContact reverse) {
    }

    // 添加机器人好友
    // 机器人没有数据库记录，用备注充当显示名称
    @Override
    @Transactional
    public void addRobotContact(String userId) {
        addContact(userId, ROBOT_USER_ID, UserContactTypeEnum.USER.getType(), ROBOT_NICKNAME, null, null, null);
    }

    // 添加联系人
    // applyRemark/applyPermission: 申请方给接收方设置的备注和权限(写入申请方行)
    // handleRemark/handlePermission: 接收方给申请方设置的备注和权限(写入接收方行)
    private void addContact(String applyUserId, String contactId, Integer contactType,
                            String applyRemark, Integer applyPermission,
                            String handleRemark, Integer handlePermission) {
        long now = System.currentTimeMillis();
        if (UserContactTypeEnum.GROUP.getType().equals(contactType)) {
            groupRoleGuard.deleteAdmin(contactId, applyUserId);
        }
        UserContact userContact = new UserContact();
        userContact.setUserId(applyUserId);
        userContact.setContactId(contactId);
        userContact.setContactType(contactType);
        userContact.setStatus(UserContactStatusEnum.FRIEND.getStatus());
        if (!StringTools.isEmpty(applyRemark)) {
            userContact.setRemark(applyRemark);
        }
        userContact.setPermission(applyPermission == null
                ? ContactPermissionEnum.ALLOW_MOMENTS.getPermission() : applyPermission);
        userContact.setCreateTime(now);
        userContact.setUpdateTime(now);
        upsertContact(userContact);
        // 如果是好友类型，则两边都需要添加联系人
        if (UserContactTypeEnum.USER.getType().equals(contactType)) {
            userContact = new UserContact();
            userContact.setUserId(contactId);
            userContact.setContactId(applyUserId);
            userContact.setContactType(contactType);
            userContact.setStatus(UserContactStatusEnum.FRIEND.getStatus());
            if (!StringTools.isEmpty(handleRemark)) {
                userContact.setRemark(handleRemark);
            }
            userContact.setPermission(handlePermission == null
                    ? ContactPermissionEnum.ALLOW_MOMENTS.getPermission() : handlePermission);
            userContact.setCreateTime(now);
            userContact.setUpdateTime(now);
            upsertContact(userContact);
        }
        // 会话id
        String sessionId = "";
        // 先生成会话id
        if (UserContactTypeEnum.USER.getType().equals(contactType)) {
            sessionId = StringTools.getChatSessionId(new String[]{applyUserId, contactId});
        } else if (UserContactTypeEnum.GROUP.getType().equals(contactType)) {
            sessionId = StringTools.getGroupChatSessionId(contactId);
        }
        // 会话id不能为空
        if (StringTools.isEmpty(sessionId)) {
            throw new AppException("会话生成失败");
        }
        ChatSession dbSession = chatSessionMapper.selectById(sessionId);
        // 对应会话不存在才创建
        if (dbSession == null) {
            ChatSession session = new ChatSession();
            session.setSessionId(sessionId);
            try {
                chatSessionMapper.insert(session);
            } catch (org.springframework.dao.DuplicateKeyException e) {
                // 并发添加同一对好友时另一个事务已创建会话，忽略
            }
        }
        // 添加用户和会话的关系（upsert 保留双方已有的 clear_time，避免重新加好友恢复已清空历史）
        chatSessionUserMapper.upsertSessionUser(applyUserId, contactId, sessionId);
        User applyUser = userMapper.selectById(applyUserId);
        if (UserContactTypeEnum.USER.getType().equals(contactType)) {
            chatSessionUserMapper.upsertSessionUser(contactId, applyUserId, sessionId);
        }
        // 如果是群聊，事务提交后再加入ChannelGroup
        if (UserContactTypeEnum.GROUP.getType().equals(contactType)) {
            TransactionUtils.afterCommit(() -> channelContextUtils.addToGroup(applyUserId, contactId));
        }
        // 事务提交后再向申请方推送添加成功消息
        final String pushSessionId = sessionId;
        TransactionUtils.afterCommit(() ->
                channelContextUtils.sendAddContact(applyUserId, contactId, contactType, pushSessionId));
        // 发送打招呼消息
        // 是单聊
        if (UserContactTypeEnum.USER.getType().equals(contactType)) {
            // 接收方向申请方发送打招呼消息
            SendMsgReq sendMsgReq = new SendMsgReq();
            sendMsgReq.setContactId(applyUserId);
            sendMsgReq.setContactType(contactType);
            sendMsgReq.setMessageType(MessageTypeEnum.TEXT.getType());
            // 机器人发送固定打招呼消息
            sendMsgReq.setMessageContent(ROBOT_USER_ID.equals(contactId) ? ROBOT_GREETING : "我已同意添加你为好友，开始聊天吧");
            chatSessionService.sendMessage(sendMsgReq, contactId);
        } else if (UserContactTypeEnum.GROUP.getType().equals(contactType)) {
            // 群聊就发送一条系统通知
            SendMsgReq sendMsgReq = new SendMsgReq();
            sendMsgReq.setContactId(contactId);
            sendMsgReq.setContactType(contactType);
            sendMsgReq.setMessageType(MessageTypeEnum.SYSTEM_NOTICE.getType());
            sendMsgReq.setMessageContent(applyUser.getNickname() + " 已加入群聊");
            chatSessionService.sendMessage(sendMsgReq, applyUserId);
        }
    }

    // 新增或更新联系人（重新加好友时清空旧备注/权限，避免残留）
    private void upsertContact(UserContact userContact) {
        LambdaUpdateWrapper<UserContact> updateWrapper = new LambdaUpdateWrapper<>();
        updateWrapper.set(UserContact::getStatus, userContact.getStatus());
        updateWrapper.set(UserContact::getRemark, userContact.getRemark());
        updateWrapper.set(UserContact::getPermission, userContact.getPermission() == null
                ? ContactPermissionEnum.ALLOW_MOMENTS.getPermission() : userContact.getPermission());
        // 重置上一段关系的免打扰/置顶/群昵称，避免重新加好友或重新入群后继承旧设置
        updateWrapper.set(UserContact::getDisturb, 0);
        updateWrapper.set(UserContact::getIsTop, 0);
        updateWrapper.set(UserContact::getGroupNickname, null);
        // 重新添加/重新入群时更新为本次加入时间，用于限制群聊历史可见范围
        updateWrapper.set(UserContact::getCreateTime, userContact.getCreateTime());
        updateWrapper.set(UserContact::getUpdateTime, userContact.getUpdateTime());
        updateWrapper.eq(UserContact::getUserId, userContact.getUserId());
        updateWrapper.eq(UserContact::getContactId, userContact.getContactId());
        if (userContactMapper.update(updateWrapper) > 0) {
            return;
        }
        try {
            userContactMapper.insert(userContact);
        } catch (org.springframework.dao.DuplicateKeyException e) {
            // 并发下另一请求已插入，改为更新
            userContactMapper.update(updateWrapper);
        }
    }

    // 机器人联系人信息(机器人没有用户表记录)
    private ContactInfoRes getRobotContactInfo() {
        String userId = UserContextUtils.getUser().getUserId();
        // 只有好友关系存在才返回信息
        UserContact userContact = userContactMapper.findByUserIdAndContactId(userId, ROBOT_USER_ID);
        if (userContact == null || !UserContactStatusEnum.FRIEND.getStatus().equals(userContact.getStatus())) {
            return null;
        }
        ContactInfoRes contactInfoRes = new ContactInfoRes();
        contactInfoRes.setContactId(ROBOT_USER_ID);
        contactInfoRes.setContactType(UserContactTypeEnum.USER.getType());
        contactInfoRes.setContactName(ROBOT_NICKNAME);
        contactInfoRes.setContactStatus(userContact.getStatus());
        contactInfoRes.setDisturb(userContact.getDisturb());
        contactInfoRes.setPersonDesc(ROBOT_PERSON_DESC);
        // 机器人没有朋友圈，隐藏朋友圈入口
        contactInfoRes.setCanViewMoments(false);
        contactInfoRes.setSessionId(StringTools.getChatSessionId(new String[]{userId, ROBOT_USER_ID}));
        return contactInfoRes;
    }

    private ContactInfoRes getUserContactInfo(User contact) {
        ContactInfoRes contactInfoRes = new ContactInfoRes();
        contactInfoRes.setContactId(contact.getUserId());
        contactInfoRes.setContactType(UserContactTypeEnum.USER.getType());
        contactInfoRes.setContactName(contact.getNickname());
        contactInfoRes.setContactStatus(UserContactStatusEnum.NOT_FRIEND.getStatus());
        User currUser = UserContextUtils.getUser();
        UserContact userContact = userContactMapper.findByUserIdAndContactId(currUser.getUserId(), contact.getUserId());
        // 有联系人状态
        if (userContact != null) {
            contactInfoRes.setContactStatus(userContact.getStatus());
            // 拉黑不解除好友关系，备注和基础资料仍按好友展示
            if (UserContactStatusEnum.isFriendOrBlocked(userContact.getStatus())
                    && !StringTools.isEmpty(userContact.getRemark())) {
                contactInfoRes.setContactName(userContact.getRemark());
            }
            // 好友（含拉黑状态）才返回免打扰、权限和基础资料
            if (UserContactStatusEnum.isFriendOrBlocked(userContact.getStatus())) {
                contactInfoRes.setDisturb(userContact.getDisturb());
                contactInfoRes.setPermission(userContact.getPermission());
                contactInfoRes.setGender(contact.getGender());
                contactInfoRes.setPersonDesc(contact.getPersonDesc());
                // 对方是否允许我看他的朋友圈（仅聊天为单向：对方设置我仅聊天，我看不到对方的朋友圈）
                UserContact reverse = userContactMapper.findByUserIdAndContactId(contact.getUserId(), currUser.getUserId());
                // 拉黑后双方朋友圈互相不可见
                boolean canViewMoments = UserContactStatusEnum.FRIEND.getStatus().equals(userContact.getStatus())
                        && (reverse == null
                        || !ContactPermissionEnum.ONLY_CHAT.getPermission().equals(reverse.getPermission()));
                contactInfoRes.setCanViewMoments(canViewMoments);
            }
        }
        // 非好友只返回添加联系人所需的最小资料，不暴露会话标识
        if (userContact != null && UserContactStatusEnum.isFriendOrBlocked(userContact.getStatus())) {
            contactInfoRes.setSessionId(StringTools.getChatSessionId(new String[]{currUser.getUserId(), contact.getUserId()}));
        }
        return contactInfoRes;
    }

    private ContactInfoRes getGroupContactInfo(Group group) {
        User currUser = UserContextUtils.getUser();
        // 获取联系人状态，非成员/非好友只能看到有限资料
        UserContact userContact = userContactMapper.findByUserIdAndContactId(currUser.getUserId(), group.getGroupId());
        boolean member = userContact != null
                && UserContactStatusEnum.FRIEND.getStatus().equals(userContact.getStatus());
        if (!member && !GroupStatusEnum.NORMAL.getStatus().equals(group.getStatus())) {
            return null;
        }
        ContactInfoRes contactInfoRes = new ContactInfoRes();
        contactInfoRes.setContactId(group.getGroupId());
        contactInfoRes.setContactType(UserContactTypeEnum.GROUP.getType());
        contactInfoRes.setContactName(group.getGroupName());
        contactInfoRes.setContactStatus(UserContactStatusEnum.NOT_FRIEND.getStatus());
        if (userContact != null) {
            contactInfoRes.setContactStatus(userContact.getStatus());
            // 如果是好友并且设置了备注
            if (member && !StringTools.isEmpty(userContact.getRemark())) {
                contactInfoRes.setContactName(userContact.getRemark());
            }
            // 群聊也支持消息免打扰
            if (member) {
                contactInfoRes.setDisturb(userContact.getDisturb());
            }
        }
        // 群状态、成员数和会话标识只对群成员返回
        if (member) {
            contactInfoRes.setGroupStatus(group.getStatus());
            LambdaQueryWrapper<UserContact> queryWrapper = new LambdaQueryWrapper<>();
            queryWrapper.eq(UserContact::getContactType, UserContactTypeEnum.GROUP.getType());
            queryWrapper.eq(UserContact::getContactId, group.getGroupId());
            queryWrapper.eq(UserContact::getStatus, UserContactStatusEnum.FRIEND.getStatus());
            Long count = userContactMapper.selectCount(queryWrapper);
            contactInfoRes.setMemberCount(count.intValue());
            contactInfoRes.setSessionId(StringTools.getGroupChatSessionId(group.getGroupId()));
        }
        return contactInfoRes;
    }
}
