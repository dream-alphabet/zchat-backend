package code.dream.zchat.service.impl;

import cn.hutool.core.bean.BeanUtil;
import code.dream.zchat.config.AppConfigProperties;
import code.dream.zchat.controller.FileController;
import code.dream.zchat.entity.enums.*;
import code.dream.zchat.entity.po.*;
import code.dream.zchat.entity.req.group.CreateGroupReq;
import code.dream.zchat.entity.req.group.UpdateGroupReq;
import code.dream.zchat.entity.res.chat.ChatMessageRes;
import code.dream.zchat.entity.res.contact.UserContactRes;
import code.dream.zchat.entity.res.group.GetGroupSettingsRes;
import code.dream.zchat.exception.AppException;
import code.dream.zchat.mapper.*;
import code.dream.zchat.service.IGroupService;
import code.dream.zchat.service.GroupRoleGuard;
import code.dream.zchat.utils.FileTools;
import code.dream.zchat.utils.StringTools;
import code.dream.zchat.utils.TransactionUtils;
import code.dream.zchat.utils.UserContextUtils;
import code.dream.zchat.websocket.utils.ChannelContextUtils;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.util.ArrayList;
import java.util.List;

import static code.dream.zchat.constants.Constants.AVATAR_FOLDER;

/**
 * <p>
 * 群组表 服务实现类
 * </p>
 *
 * @author dream
 * @since 2026-02-11
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class GroupServiceImpl extends ServiceImpl<GroupMapper, Group> implements IGroupService {
    private final ChatSessionMapper chatSessionMapper;
    private final ChatSessionUserMapper chatSessionUserMapper;
    private final UserContactMapper userContactMapper;
    private final ChannelContextUtils channelContextUtils;
    private final UserContactApplyMapper userContactApplyMapper;
    private final AppConfigProperties appConfigProperties;
    private final ChatMessageMapper chatMessageMapper;
    private final GroupFileMapper groupFileMapper;
    private final GroupFileFolderMapper groupFileFolderMapper;
    private final GroupFileUploadMapper groupFileUploadMapper;
    private final GroupRoleGuard groupRoleGuard;
    private final code.dream.zchat.mapper.UserMapper userMapper;
    private final code.dream.zchat.mapper.GroupAdminMapper groupAdminMapper;

    @Override
    @Transactional
    public void createGroup(CreateGroupReq createGroupReq) {
        String groupName = createGroupReq.getGroupName();
        LambdaQueryWrapper<Group> queryWrapper = new LambdaQueryWrapper<>();
        queryWrapper.eq(Group::getGroupName, groupName)
                .eq(Group::getStatus, GroupStatusEnum.NORMAL.getStatus());
        if (exists(queryWrapper)) {
            throw new AppException("群名称已存在");
        }
        // 生成群id（随机ID可能碰撞，撞主键时重试）
        String groupId = StringTools.getGroupId();
        for (int attempt = 0; attempt < 3; attempt++) {
            if (!exists(new LambdaQueryWrapper<Group>().eq(Group::getGroupId, groupId))) {
                break;
            }
            if (attempt == 2) {
                throw new AppException("创建群聊失败，请重试");
            }
            groupId = StringTools.getGroupId();
        }
        // 当前用户(群主)
        String currId = UserContextUtils.getUser().getUserId();
        // 群公告
        String groupNotice = createGroupReq.getGroupNotice();
        if (groupNotice == null) {
            groupNotice = "";
        }
        // 群封面：事务前先校验图片格式/大小/尺寸，非法封面直接拒绝，避免群创建后才发现失败
        MultipartFile cover = createGroupReq.getCover();
        if (cover != null) {
            FileTools.validateAvatar(cover);
        }
        long now = System.currentTimeMillis();
        // 新建群聊
        Group group = new Group();
        group.setGroupId(groupId);
        group.setGroupName(groupName);
        group.setGroupNotice(groupNotice);
        group.setGroupOwnerId(currId);
        group.setJoinType(JoinTypeEnum.NEED_CHECK.getType());
        group.setStatus(GroupStatusEnum.NORMAL.getStatus());
        group.setCreateTime(now);
        try {
            save(group);
        } catch (org.springframework.dao.DuplicateKeyException e) {
            // 数据库唯一索引兜底（并发创建同名群）
            throw new AppException("群名称已存在");
        }
        // 新增会话
        String sessionId = StringTools.getGroupChatSessionId(groupId);
        ChatSession chatSession = new ChatSession();
        chatSession.setSessionId(sessionId);
        chatSessionMapper.insert(chatSession);
        ChatSessionUser chatSessionUser = new ChatSessionUser();
        chatSessionUser.setSessionId(sessionId);
        chatSessionUser.setUserId(currId);
        chatSessionUser.setContactId(groupId);
        chatSessionUserMapper.insert(chatSessionUser);
        // 新增联系人
        UserContact userContact = new UserContact();
        userContact.setUserId(currId);
        userContact.setContactId(groupId);
        userContact.setContactType(UserContactTypeEnum.GROUP.getType());
        userContact.setStatus(UserContactStatusEnum.FRIEND.getStatus());
        userContact.setCreateTime(now);
        userContact.setUpdateTime(now);
        userContactMapper.insert(userContact);
        // 数据库行已插入（事务未提交）再写封面：失败让事务整体回滚，提交失败则删掉封面
        if (cover != null) {
            String avatarDir = appConfigProperties.getFileFolder() + "/" + AVATAR_FOLDER;
            FileTools.saveAvatar(cover, groupId, avatarDir);
            final String rollbackCoverPath = avatarDir + "/" + groupId + ".jpg";
            TransactionUtils.onRollback(() -> {
                java.io.File saved = new java.io.File(rollbackCoverPath);
                if (saved.exists() && !saved.delete()) {
                    log.warn("回滚删除群封面失败, path: {}", rollbackCoverPath);
                }
            });
        }
        final String pushGroupId = groupId;
        TransactionUtils.afterCommit(() -> {
            channelContextUtils.addToGroup(currId, pushGroupId);
        });
    }

    @Override
    public GetGroupSettingsRes getGroupSettings(String groupId) {
        Group group = checkGroupMember(groupId);
        GetGroupSettingsRes res = new GetGroupSettingsRes();
        res.setGroup(group);
        List<UserContactRes> groupMembers = userContactMapper.getGroupMembers(groupId);
        res.setMembers(groupMembers);
        res.setAdminUserIds(groupRoleGuard.listAdminIds(groupId));
        return res;
    }

    @Override
    public List<UserContactRes> searchMember(String groupId, String keywords) {
        checkGroupMember(groupId);
        return userContactMapper.searchGroupMember(groupId, keywords);
    }

    // 校验当前用户是群成员且群未解散，防止越权查看群信息
    private Group checkGroupMember(String groupId) {
        String currUserId = UserContextUtils.getUser().getUserId();
        UserContact userContact = userContactMapper.findByUserIdAndContactId(currUserId, groupId);
        if (userContact == null || !UserContactStatusEnum.FRIEND.getStatus().equals(userContact.getStatus())) {
            throw new AppException("您不是该群成员");
        }
        Group group = getById(groupId);
        if (group == null) {
            throw new AppException("群聊不存在");
        }
        if (!GroupStatusEnum.NORMAL.getStatus().equals(group.getStatus())) {
            throw new AppException("群聊已解散");
        }
        return group;
    }

    @Override
    @Transactional
    public void dissolve(String groupId) {
        // 锁定群行，和同意入群申请串行，避免向已解散的群加人
        Group group = baseMapper.selectByIdForUpdate(groupId);
        // 参数校验
        if (group == null) {
            throw new AppException("群聊不存在");
        }
        if (!GroupStatusEnum.NORMAL.getStatus().equals(group.getStatus())) {
            throw new AppException("群聊状态异常");
        }
        // 只有群主才可以解散群聊
        String currUserId = UserContextUtils.getUser().getUserId();
        if (!currUserId.equals(group.getGroupOwnerId())) {
            throw new AppException("只有群主才能解散群聊");
        }
        // 更新群聊状态为已解散
        LambdaUpdateWrapper<Group> updateWrapper = new LambdaUpdateWrapper<>();
        updateWrapper.set(Group::getStatus, GroupStatusEnum.DISSOLVE.getStatus());
        updateWrapper.eq(Group::getGroupId, groupId);
        update(updateWrapper);
        // 删除当前用户(群主)与群聊的联系人和会话信息
        String sessionId = StringTools.getGroupChatSessionId(groupId);
        userContactMapper.updateUserContactStatus(currUserId, groupId, UserContactStatusEnum.DELETE.getStatus());
        TransactionUtils.afterCommit(() -> FileController.evictUser(currUserId));
        chatSessionUserMapper.deleteSessionUser(currUserId, groupId);
        // 删除所有群聊申请
        userContactApplyMapper.deleteByGroupId(groupId);
        // 清理群管理员
        groupRoleGuard.deleteAdmins(groupId);
        // 清理群文件与文件夹记录，共享 chat_file/磁盘由孤儿清理回收
        groupFileMapper.deleteByGroupId(groupId);
        groupFileFolderMapper.deleteByGroupId(groupId);
        groupFileUploadMapper.deleteByGroupId(groupId);
        // 新增一个系统通知("群聊已解散")
        ChatMessageRes res = insertGroupSystemMsg(groupId, sessionId, currUserId, group, "群聊已解散");
        // 通知其他群成员群聊已解散
        TransactionUtils.afterCommit(() -> channelContextUtils.dissolveGroup(groupId, res));
        // 这里的策略是暂且保留其他群成员和群聊的好友关系
        // 前端页面会显示群聊已解散，用户可以自行删除群聊
    }

    @Override
    @Transactional
    public void updateGroup(String groupId, UpdateGroupReq updateGroupReq) {
        // 与 dissolve/handleApply 使用同一群行锁，避免解散后仍写入群名和系统通知
        Group group = baseMapper.selectByIdForUpdate(groupId);
        if (group == null || !GroupStatusEnum.NORMAL.getStatus().equals(group.getStatus())) {
            throw new AppException("群聊不存在");
        }
        String currUserId = UserContextUtils.getUser().getUserId();
        boolean owner = currUserId.equals(group.getGroupOwnerId());
        boolean admin = !owner && groupRoleGuard.isAdminForShare(groupId, currUserId);
        if (!owner && !admin) {
            throw new AppException("只有群主或管理员才可以操作");
        }
        String groupName = updateGroupReq.getGroupName();
        String groupNotice = updateGroupReq.getGroupNotice();
        if (!owner && groupName != null) {
            throw new AppException("只有群主才可以修改群名称");
        }
        boolean nameProvided = !StringTools.isEmpty(groupName);
        boolean noticeProvided = groupNotice != null;
        if (!nameProvided && !noticeProvided) {
            throw new AppException("没有需要更新的内容");
        }
        // 值没变就不写库也不发系统通知，避免误触“完成”在群里刷出并不存在的变更
        boolean updateName = nameProvided && !groupName.equals(group.getGroupName());
        String oldNotice = group.getGroupNotice() == null ? "" : group.getGroupNotice();
        String newNotice = StringTools.isEmpty(groupNotice) ? "" : groupNotice;
        boolean updateNotice = noticeProvided && !newNotice.equals(oldNotice);
        if (!updateName && !updateNotice) {
            return;
        }
        // 改名时同样校验群名唯一（与创建保持一致，已解散群不占用群名）
        if (updateName && exists(new LambdaQueryWrapper<Group>()
                .eq(Group::getGroupName, groupName)
                .eq(Group::getStatus, GroupStatusEnum.NORMAL.getStatus())
                .ne(Group::getGroupId, groupId))) {
            throw new AppException("群名称已存在");
        }
        LambdaUpdateWrapper<Group> updateWrapper = new LambdaUpdateWrapper<>();
        updateWrapper.set(updateName, Group::getGroupName, groupName);
        if (updateNotice) {
            updateWrapper.set(Group::getGroupNotice, newNotice);
        }
        updateWrapper.eq(Group::getGroupId, groupId);
        try {
            update(updateWrapper);
        } catch (org.springframework.dao.DuplicateKeyException e) {
            // 数据库唯一索引兜底（并发改名撞名）
            throw new AppException("群名称已存在");
        }
        String sessionId = StringTools.getGroupChatSessionId(groupId);
        List<ChatMessageRes> messageList = new ArrayList<>();
        // 系统通知里的 contactName 用修改后的新群名
        if (updateName) {
            group.setGroupName(groupName);
        }
        // 新增系统通知：群主修改群名称为xxx
        if (updateName) {
            String messageContent = "群主修改群名称为\"" + groupName + "\"";
            ChatMessageRes msg = insertGroupSystemMsg(groupId, sessionId, currUserId, group, messageContent);
            messageList.add(msg);
        }
        // 新增系统通知：群主修改或清空了群公告
        if (updateNotice) {
            String roleName = owner ? "群主" : "管理员";
            String messageContent = StringTools.isEmpty(newNotice)
                    ? roleName + "清空了群公告" : roleName + "修改了群公告";
            ChatMessageRes msg = insertGroupSystemMsg(groupId, sessionId, currUserId, group, messageContent);
            messageList.add(msg);
        }
        // 通知群成员（只改公告时请求里的 groupName 为空，推送沿用当前群名）
        String pushGroupName = updateName ? groupName : group.getGroupName();
        TransactionUtils.afterCommit(() -> channelContextUtils.updateGroup(groupId, sessionId, pushGroupName, messageList));
    }

    @Override
    @Transactional
    public void setAdmin(String groupId, String userId) {
        Group group = lockNormalGroup(groupId);
        String currUserId = UserContextUtils.getUser().getUserId();
        requireOwner(group, currUserId);
        if (userId.equals(group.getGroupOwnerId())) {
            throw new AppException("群主不能设为管理员");
        }
        if (groupRoleGuard.findActiveMemberForShare(groupId, userId) == null) {
            throw new AppException("对方不是该群成员");
        }
        List<String> adminIds = groupRoleGuard.listAdminIdsForShare(groupId);
        if (adminIds.contains(userId)) {
            return;
        }
        if (adminIds.size() >= 5) {
            throw new AppException("管理员最多 5 人");
        }
        GroupAdmin admin = new GroupAdmin()
                .setGroupId(groupId)
                .setUserId(userId)
                .setCreateTime(System.currentTimeMillis());
        groupAdminMapper.insert(admin);
        notifyGroup(group, currUserId, getNickname(userId) + " 已被群主设为管理员");
    }

    @Override
    @Transactional
    public void removeAdmin(String groupId, String userId) {
        Group group = lockNormalGroup(groupId);
        String currUserId = UserContextUtils.getUser().getUserId();
        requireOwner(group, currUserId);
        if (!groupRoleGuard.listAdminIdsForShare(groupId).contains(userId)) {
            throw new AppException("该成员不是管理员");
        }
        groupRoleGuard.deleteAdmin(groupId, userId);
        notifyGroup(group, currUserId, getNickname(userId) + " 的管理员身份已被取消");
    }

    @Override
    @Transactional
    public void removeMember(String groupId, String userId) {
        Group group = lockNormalGroup(groupId);
        String currUserId = UserContextUtils.getUser().getUserId();
        boolean owner = groupRoleGuard.isOwner(group, currUserId);
        boolean admin = !owner && groupRoleGuard.isAdminForShare(groupId, currUserId);
        if (!owner && !admin) {
            throw new AppException("只有群主或管理员才可以操作");
        }
        if (userId.equals(currUserId)) {
            throw new AppException("不能移出自己");
        }
        if (userId.equals(group.getGroupOwnerId())) {
            throw new AppException("不能移出群主");
        }
        List<String> adminIds = groupRoleGuard.listAdminIdsForShare(groupId);
        if (!owner && adminIds.contains(userId)) {
            throw new AppException("管理员不能移出其他管理员");
        }
        if (groupRoleGuard.findActiveMemberForShare(groupId, userId) == null) {
            throw new AppException("对方不是该群成员");
        }
        String noticeContent = getNickname(userId)
                + (owner ? " 已被群主移出群聊" : " 已被管理员移出群聊");
        groupRoleGuard.deleteAdmin(groupId, userId);
        userContactMapper.updateUserContactStatus(userId, groupId, UserContactStatusEnum.DELETE.getStatus());
        chatSessionUserMapper.deleteSessionUser(userId, groupId);
        String sessionId = StringTools.getGroupChatSessionId(groupId);
        ChatMessageRes notice = insertGroupSystemMsg(groupId, sessionId, currUserId, group, noticeContent);
        String groupName = group.getGroupName();
        TransactionUtils.afterCommit(() -> {
            FileController.evictUser(userId);
            channelContextUtils.removeFromGroup(userId, groupId);
            channelContextUtils.sendDeleteContact(userId, groupId, UserContactTypeEnum.GROUP.getType());
            channelContextUtils.updateGroup(groupId, sessionId, groupName, List.of(notice));
        });
    }

    @Override
    @Transactional
    public void transferOwner(String groupId, String userId) {
        Group group = lockNormalGroup(groupId);
        String currUserId = UserContextUtils.getUser().getUserId();
        requireOwner(group, currUserId);
        if (userId.equals(currUserId)) {
            throw new AppException("群主不能转让给自己");
        }
        if (groupRoleGuard.findActiveMemberForShare(groupId, userId) == null) {
            throw new AppException("对方不是该群成员");
        }
        LambdaUpdateWrapper<Group> updateWrapper = new LambdaUpdateWrapper<>();
        updateWrapper.set(Group::getGroupOwnerId, userId);
        updateWrapper.eq(Group::getGroupId, groupId);
        update(updateWrapper);
        groupRoleGuard.deleteAdmin(groupId, userId);
        notifyGroup(group, currUserId, getNickname(userId) + " 已成为新群主");
    }

    private Group lockNormalGroup(String groupId) {
        Group group = baseMapper.selectByIdForUpdate(groupId);
        if (group == null) {
            throw new AppException("群聊不存在");
        }
        if (!GroupStatusEnum.NORMAL.getStatus().equals(group.getStatus())) {
            throw new AppException("群聊已解散");
        }
        return group;
    }

    private void requireOwner(Group group, String currUserId) {
        if (!groupRoleGuard.isOwner(group, currUserId)) {
            throw new AppException("只有群主才可以操作");
        }
    }

    private String getNickname(String userId) {
        User user = userMapper.selectById(userId);
        if (user == null || StringTools.isEmpty(user.getNickname())) {
            return userId;
        }
        return user.getNickname();
    }

    private void notifyGroup(Group group, String operatorId, String content) {
        String sessionId = StringTools.getGroupChatSessionId(group.getGroupId());
        ChatMessageRes notice = insertGroupSystemMsg(group.getGroupId(), sessionId, operatorId, group, content);
        String groupName = group.getGroupName();
        TransactionUtils.afterCommit(() -> channelContextUtils.updateGroup(
                group.getGroupId(), sessionId, groupName, List.of(notice)));
    }

    // 插入群聊系统通知消息
    private ChatMessageRes insertGroupSystemMsg(String groupId, String sessionId, String sendUserId, Group group, String messageContent) {
        long now = System.currentTimeMillis();
        ChatMessage chatMessage = new ChatMessage();
        chatMessage.setSessionId(sessionId);
        chatMessage.setMessageType(MessageTypeEnum.SYSTEM_NOTICE.getType());
        chatMessage.setMessageContent(messageContent);
        chatMessage.setContactId(groupId);
        chatMessage.setContactType(UserContactTypeEnum.GROUP.getType());
        chatMessage.setStatus(MessageStatusEnum.SENT.getStatus());
        chatMessage.setSendTime(now);
        chatMessageMapper.insert(chatMessage);
        // 更新会话lastMessage
        LambdaUpdateWrapper<ChatSession> updateSessionWrapper = new LambdaUpdateWrapper<>();
        updateSessionWrapper.eq(ChatSession::getSessionId, sessionId);
        updateSessionWrapper.and(w -> w.isNull(ChatSession::getLastReceiveTime)
                .or().le(ChatSession::getLastReceiveTime, now));
        updateSessionWrapper.set(ChatSession::getLastMessage, messageContent);
        updateSessionWrapper.set(ChatSession::getLastReceiveTime, now);
        chatSessionMapper.update(updateSessionWrapper);
        ChatMessageRes res = BeanUtil.copyProperties(chatMessage, ChatMessageRes.class);
        res.setSendUserId(sendUserId);
        res.setContactName(group.getGroupName());
        return res;
    }
}
