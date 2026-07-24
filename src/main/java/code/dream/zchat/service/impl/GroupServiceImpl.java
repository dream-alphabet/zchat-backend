package code.dream.zchat.service.impl;

import cn.hutool.core.bean.BeanUtil;
import code.dream.zchat.config.AppConfig;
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
import code.dream.zchat.utils.FileTools;
import code.dream.zchat.utils.StringTools;
import code.dream.zchat.utils.UserContextUtils;
import code.dream.zchat.websocket.utils.ChannelContextUtils;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.RequiredArgsConstructor;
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
@Service
@RequiredArgsConstructor
public class GroupServiceImpl extends ServiceImpl<GroupMapper, Group> implements IGroupService {
    private final ChatSessionMapper chatSessionMapper;
    private final ChatSessionUserMapper chatSessionUserMapper;
    private final UserContactMapper userContactMapper;
    private final ChannelContextUtils channelContextUtils;
    private final UserContactApplyMapper userContactApplyMapper;
    private final AppConfig appConfig;
    private final ChatMessageMapper chatMessageMapper;

    @Override
    @Transactional
    public void createGroup(CreateGroupReq createGroupReq) {
        String groupName = createGroupReq.getGroupName();
        LambdaQueryWrapper<Group> queryWrapper = new LambdaQueryWrapper<>();
        queryWrapper.eq(Group::getGroupName, groupName);
        if (exists(queryWrapper)) {
            throw new AppException("群名称已存在");
        }
        // 生成群id
        String groupId = StringTools.getGroupId();
        // 当前用户(群主)
        String currId = UserContextUtils.getUser().getUserId();
        // 群公告
        String groupNotice = createGroupReq.getGroupNotice();
        // 群封面
        MultipartFile cover = createGroupReq.getCover();
        // 保存群封面
        if (cover != null) {
            FileTools.saveAvatar(cover, groupId, appConfig.getFileFolder() + "/" + AVATAR_FOLDER);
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
        save(group);
        // 新增会话
        String sessionId = StringTools.getGroupChatSessionId(groupId);
        ChatSession chatSession = new ChatSession();
        chatSession.setSessionId(sessionId);
        chatSessionMapper.insert(chatSession);
        ChatSessionUser chatSessionUser = new ChatSessionUser();
        chatSessionUser.setSessionId(sessionId);
        chatSessionUser.setUserId(currId);
        chatSessionUser.setContactId(groupId);
        chatSessionUser.setContactName(groupName);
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
        channelContextUtils.addToGroup(currId, groupId);
    }

    @Override
    public GetGroupSettingsRes getGroupSettings(String groupId) {
        GetGroupSettingsRes res = new GetGroupSettingsRes();
        Group group = getById(groupId);
        // 群聊不存在
        if (group == null) {
            throw new AppException("群聊不存在");
        }
        res.setGroup(group);
        List<UserContactRes> groupMembers = userContactMapper.getGroupMembers(groupId);
        res.setMembers(groupMembers);
        return res;
    }

    @Override
    public List<UserContactRes> searchMember(String groupId, String keywords) {
        return userContactMapper.searchGroupMember(groupId, keywords);
    }

    @Override
    @Transactional
    public void dissolve(String groupId) {
        Group group = getById(groupId);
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
        chatSessionUserMapper.deleteSessionUser(currUserId, groupId);
        // 删除所有群聊申请
        userContactApplyMapper.deleteByGroupId(groupId);
        // 新增一个系统通知("群聊已解散")
        ChatMessageRes res = insertGroupSystemMsg(groupId, sessionId, currUserId, group, "群聊已解散");
        // 通知其他群成员群聊已解散
        channelContextUtils.dissolveGroup(groupId, res);
        // 这里的策略是暂且保留其他群成员和群聊的好友关系
        // 前端页面会显示群聊已解散，用户可以自行删除群聊
    }

    @Override
    @Transactional
    public void updateGroup(String groupId, UpdateGroupReq updateGroupReq) {
        Group group = getById(groupId);
        if (group == null || !GroupStatusEnum.NORMAL.getStatus().equals(group.getStatus())) {
            throw new AppException("群聊不存在");
        }
        String currUserId = UserContextUtils.getUser().getUserId();
        if (!currUserId.equals(group.getGroupOwnerId())) {
            throw new AppException("只有群主才可以修改");
        }
        String groupName = updateGroupReq.getGroupName();
        String groupNotice = updateGroupReq.getGroupNotice();
        LambdaUpdateWrapper<Group> updateWrapper = new LambdaUpdateWrapper<>();
        updateWrapper.set(!StringTools.isEmpty(groupName), Group::getGroupName, groupName);
        updateWrapper.set(!StringTools.isEmpty(groupNotice), Group::getGroupNotice, groupNotice);
        updateWrapper.eq(Group::getGroupId, groupId);
        update(updateWrapper);
        String sessionId = StringTools.getGroupChatSessionId(groupId);
        List<ChatMessageRes> messageList = new ArrayList<>();
        // 新增系统通知：群主修改群名称为xxx
        if (!StringTools.isEmpty(groupName)) {
            String messageContent = "群主修改群名称为\"" + groupName + "\"";
            ChatMessageRes msg = insertGroupSystemMsg(groupId, sessionId, "", group, messageContent);
            messageList.add(msg);
        }
        // 新增系统通知：群主修改了群公告
        if (!StringTools.isEmpty(groupNotice)) {
            ChatMessageRes msg = insertGroupSystemMsg(groupId, sessionId, "", group, "群主修改了群公告");
            messageList.add(msg);
        }
        // 通知群成员
        channelContextUtils.updateGroup(groupId, sessionId, groupName, messageList);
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
        updateSessionWrapper.set(ChatSession::getLastMessage, messageContent);
        updateSessionWrapper.set(ChatSession::getLastReceiveTime, now);
        chatSessionMapper.update(updateSessionWrapper);
        ChatMessageRes res = BeanUtil.copyProperties(chatMessage, ChatMessageRes.class);
        res.setSendUserId(sendUserId);
        res.setContactName(group.getGroupName());
        return res;
    }
}
