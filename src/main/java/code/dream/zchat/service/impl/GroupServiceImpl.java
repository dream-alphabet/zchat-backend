package code.dream.zchat.service.impl;

import code.dream.zchat.config.AppConfig;
import code.dream.zchat.entity.enums.GroupStatusEnum;
import code.dream.zchat.entity.enums.JoinTypeEnum;
import code.dream.zchat.entity.enums.UserContactStatusEnum;
import code.dream.zchat.entity.enums.UserContactTypeEnum;
import code.dream.zchat.entity.po.ChatSession;
import code.dream.zchat.entity.po.ChatSessionUser;
import code.dream.zchat.entity.po.Group;
import code.dream.zchat.entity.po.UserContact;
import code.dream.zchat.entity.req.group.CreateGroupReq;
import code.dream.zchat.entity.res.contact.UserContactRes;
import code.dream.zchat.entity.res.group.GetGroupSettingsRes;
import code.dream.zchat.exception.AppException;
import code.dream.zchat.mapper.ChatSessionMapper;
import code.dream.zchat.mapper.ChatSessionUserMapper;
import code.dream.zchat.mapper.GroupMapper;
import code.dream.zchat.mapper.UserContactMapper;
import code.dream.zchat.service.IGroupService;
import code.dream.zchat.utils.FileTools;
import code.dream.zchat.utils.StringTools;
import code.dream.zchat.utils.UserContextUtils;
import code.dream.zchat.websocket.utils.ChannelContextUtils;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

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
    private final AppConfig appConfig;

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
        group.setStatus(GroupStatusEnum.NORMAL.getType());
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
}
