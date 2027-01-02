package code.dream.zchat.service.impl;

import code.dream.zchat.config.AppConfigProperties;
import code.dream.zchat.entity.enums.UserContactStatusEnum;
import code.dream.zchat.entity.enums.UserContactTypeEnum;
import code.dream.zchat.entity.po.ChatMessage;
import code.dream.zchat.entity.po.Group;
import code.dream.zchat.entity.po.GroupAdmin;
import code.dream.zchat.entity.po.User;
import code.dream.zchat.entity.po.UserContact;
import code.dream.zchat.entity.req.group.CreateGroupReq;
import code.dream.zchat.entity.req.group.UpdateGroupReq;
import code.dream.zchat.entity.res.chat.ChatMessageRes;
import code.dream.zchat.exception.AppException;
import code.dream.zchat.mapper.*;
import code.dream.zchat.service.GroupRoleGuard;
import code.dream.zchat.utils.UserContextUtils;
import code.dream.zchat.utils.FileTools;
import code.dream.zchat.websocket.utils.ChannelContextUtils;
import code.dream.zchat.service.GroupRoleGuard;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class GroupServiceImplTest {

    @Mock
    GroupMapper groupMapper;
    @Mock
    ChatSessionMapper chatSessionMapper;
    @Mock
    ChatSessionUserMapper chatSessionUserMapper;
    @Mock
    UserContactMapper userContactMapper;
    @Mock
    ChannelContextUtils channelContextUtils;
    @Mock
    UserContactApplyMapper userContactApplyMapper;
    @Mock
    AppConfigProperties appConfigProperties;
    @Mock
    ChatMessageMapper chatMessageMapper;
    @Mock
    GroupFileMapper groupFileMapper;
    @Mock
    GroupFileFolderMapper groupFileFolderMapper;
    @Mock
    GroupFileUploadMapper groupFileUploadMapper;
    @Mock
    GroupRoleGuard groupRoleGuard;
    @Mock
    UserMapper userMapper;
    @Mock
    GroupAdminMapper groupAdminMapper;

    GroupServiceImpl service;

    @BeforeEach
    void setUp() {
        com.baomidou.mybatisplus.core.metadata.TableInfoHelper.initTableInfo(
                new org.apache.ibatis.builder.MapperBuilderAssistant(
                        new com.baomidou.mybatisplus.core.MybatisConfiguration(), ""),
                Group.class);
        service = new GroupServiceImpl(chatSessionMapper, chatSessionUserMapper, userContactMapper,
                channelContextUtils, userContactApplyMapper, appConfigProperties, chatMessageMapper,
                groupFileMapper, groupFileFolderMapper, groupFileUploadMapper,
                groupRoleGuard, userMapper, groupAdminMapper);
        ReflectionTestUtils.setField(service, "baseMapper", groupMapper);
        User user = new User();
        user.setUserId("U1");
        UserContextUtils.setUser(user);
    }

    @AfterEach
    void tearDown() {
        UserContextUtils.removeUser();
    }

    // 群解散后原成员不能继续查看群设置/成员列表
    @Test
    void dissolvedGroupMemberCannotReadSettings() {
        code.dream.zchat.entity.po.UserContact member = new code.dream.zchat.entity.po.UserContact();
        member.setUserId("U1");
        member.setContactId("G1");
        member.setStatus(code.dream.zchat.entity.enums.UserContactStatusEnum.FRIEND.getStatus());
        when(userContactMapper.findByUserIdAndContactId("U1", "G1")).thenReturn(member);
        Group group = new Group();
        group.setGroupId("G1");
        group.setStatus(code.dream.zchat.entity.enums.GroupStatusEnum.DISSOLVE.getStatus());
        when(groupMapper.selectById("G1")).thenReturn(group);

        assertThatThrownBy(() -> service.getGroupSettings("G1"))
                .isInstanceOf(AppException.class)
                .hasMessage("群聊已解散");
        assertThatThrownBy(() -> service.searchMember("G1", "a"))
                .isInstanceOf(AppException.class)
                .hasMessage("群聊已解散");
    }

    // 应用层校验：同名群直接拒绝
    @Test
    void createGroupDuplicateNameRejected() {
        when(groupMapper.exists(any())).thenReturn(true);
        CreateGroupReq req = new CreateGroupReq();
        req.setGroupName("dup");

        assertThatThrownBy(() -> service.createGroup(req))
                .isInstanceOf(AppException.class)
                .hasMessage("群名称已存在");
        verify(groupMapper, never()).insert(any(Group.class));
    }

    // 非法群封面在事务写库前就拒绝，避免群创建成功后才报错
    @Test
    void createGroupInvalidCoverRejectedBeforeInsert() {
        when(groupMapper.exists(any())).thenReturn(false);
        CreateGroupReq req = new CreateGroupReq();
        req.setGroupName("newGroup");
        req.setCover(new MockMultipartFile("cover", "c.png", "image/png", "not-image".getBytes()));

        assertThatThrownBy(() -> service.createGroup(req))
                .isInstanceOf(AppException.class)
                .hasMessage("无法读取图片文件");
        verify(groupMapper, never()).insert(any(Group.class));
    }

    // 并发建群：应用层查重都通过，靠唯一索引兜底转成友好提示
    @Test
    void createGroupConcurrentDuplicateNameRejected() {
        when(groupMapper.exists(any())).thenReturn(false);
        when(groupMapper.insert(any(Group.class)))
                .thenThrow(new DuplicateKeyException("Duplicate entry 'dup' for key 'group_info.uk_group_name'"));
        CreateGroupReq req = new CreateGroupReq();
        req.setGroupName("dup");

        assertThatThrownBy(() -> service.createGroup(req))
                .isInstanceOf(AppException.class)
                .hasMessage("群名称已存在");
    }

    // 群封面写盘失败时异常要冒出去让事务回滚，接口不能返回创建成功
    @Test
    void createGroupCoverSaveFailurePropagates() {
        when(groupMapper.exists(any())).thenReturn(false);
        CreateGroupReq req = new CreateGroupReq();
        req.setGroupName("newGroup");
        req.setCover(new MockMultipartFile("cover", "c.png", "image/png", new byte[]{1}));
        try (MockedStatic<FileTools> mocked = mockStatic(FileTools.class)) {
            mocked.when(() -> FileTools.saveAvatar(any(), anyString(), anyString()))
                    .thenThrow(new AppException("群封面保存失败"));

            assertThatThrownBy(() -> service.createGroup(req))
                    .isInstanceOf(AppException.class)
                    .hasMessage("群封面保存失败");
            verify(groupMapper).insert(any(Group.class));
        }
    }

    // 空更新请求直接拒绝，不能生成没有 SET 的 UPDATE
    @Test
    void updateGroupEmptyRequestRejected() {
        Group group = new Group();
        group.setGroupId("G1");
        group.setGroupOwnerId("U1");
        group.setStatus(0);
        when(groupMapper.selectByIdForUpdate("G1")).thenReturn(group);
        UpdateGroupReq req = new UpdateGroupReq();

        assertThatThrownBy(() -> service.updateGroup("G1", req))
                .isInstanceOf(AppException.class)
                .hasMessage("没有需要更新的内容");
        verify(groupMapper, never()).update(any());
    }

    // 改名撞到别人的群名
    @Test
    void updateGroupDuplicateNameRejected() {
        Group group = new Group();
        group.setGroupId("G1");
        group.setGroupName("old");
        group.setGroupOwnerId("U1");
        group.setStatus(0);
        when(groupMapper.selectByIdForUpdate("G1")).thenReturn(group);
        when(groupMapper.exists(any())).thenReturn(true);
        UpdateGroupReq req = new UpdateGroupReq();
        req.setGroupName("taken");

        assertThatThrownBy(() -> service.updateGroup("G1", req))
                .isInstanceOf(AppException.class)
                .hasMessage("群名称已存在");
        verify(groupMapper, never()).updateById(any(Group.class));
    }

    // 群名/公告没变时不写库也不发系统通知（前端置灰之外的后端兜底）
    @Test
    void updateGroupNoopDoesNotWriteOrNotify() {
        Group group = new Group();
        group.setGroupId("G1");
        group.setGroupName("old");
        group.setGroupNotice("notice");
        group.setGroupOwnerId("U1");
        group.setStatus(0);
        when(groupMapper.selectByIdForUpdate("G1")).thenReturn(group);
        UpdateGroupReq req = new UpdateGroupReq();
        req.setGroupName("old");
        req.setGroupNotice("notice");

        service.updateGroup("G1", req);

        verify(groupMapper, never()).update(any());
        verifyNoInteractions(chatMessageMapper);
        verify(channelContextUtils, never()).updateGroup(any(), any(), any(), any());
    }

    // 解散群聊时清理群文件与文件夹记录，共享文件实体交给孤儿清理任务
    @Test
    void dissolveDeletesGroupFileRecords() {
        com.baomidou.mybatisplus.core.metadata.TableInfoHelper.initTableInfo(
                new org.apache.ibatis.builder.MapperBuilderAssistant(
                        new com.baomidou.mybatisplus.core.MybatisConfiguration(), ""),
                code.dream.zchat.entity.po.ChatSession.class);
        Group group = new Group();
        group.setGroupId("G1");
        group.setGroupName("g");
        group.setGroupOwnerId("U1");
        group.setStatus(0);
        when(groupMapper.selectByIdForUpdate("G1")).thenReturn(group);

        service.dissolve("G1");

        verify(groupFileMapper).deleteByGroupId("G1");
        verify(groupFileFolderMapper).deleteByGroupId("G1");
        verify(groupFileUploadMapper).deleteByGroupId("G1");
        verify(groupRoleGuard).deleteAdmins("G1");
    }

    private void loginAs(String userId) {
        User user = new User();
        user.setUserId(userId);
        UserContextUtils.setUser(user);
    }

    private Group normalGroup(String ownerId) {
        Group group = new Group();
        group.setGroupId("G1");
        group.setGroupName("测试群");
        group.setGroupNotice("");
        group.setGroupOwnerId(ownerId);
        group.setStatus(0);
        return group;
    }

    private UserContact member(String userId) {
        UserContact contact = new UserContact();
        contact.setUserId(userId);
        contact.setContactId("G1");
        contact.setContactType(UserContactTypeEnum.GROUP.getType());
        contact.setStatus(UserContactStatusEnum.FRIEND.getStatus());
        return contact;
    }

    private void stubNickname(String userId, String nickname) {
        User user = new User();
        user.setUserId(userId);
        user.setNickname(nickname);
        when(userMapper.selectById(userId)).thenReturn(user);
    }

    @SuppressWarnings("unchecked")
    private void assertNotice(String content, String operatorId) {
        ArgumentCaptor<List<ChatMessageRes>> captor = ArgumentCaptor.forClass(List.class);
        verify(channelContextUtils).updateGroup(eq("G1"), anyString(), eq("测试群"), captor.capture());
        assertThat(captor.getValue()).hasSize(1);
        assertThat(captor.getValue().get(0).getMessageContent()).isEqualTo(content);
        assertThat(captor.getValue().get(0).getSendUserId()).isEqualTo(operatorId);
    }

    @Test
    void getGroupSettingsReturnsActiveAdminIds() {
        Group group = normalGroup("U1");
        when(userContactMapper.findByUserIdAndContactId("U1", "G1")).thenReturn(member("U1"));
        when(groupMapper.selectById("G1")).thenReturn(group);
        when(groupRoleGuard.listAdminIds("G1")).thenReturn(List.of("U2", "U3"));
        when(userContactMapper.getGroupMembers("G1")).thenReturn(List.of());

        var res = service.getGroupSettings("G1");

        assertThat(res.getAdminUserIds()).containsExactly("U2", "U3");
    }

    @Test
    void setAdminAddsAdminAndNotifies() {
        Group group = normalGroup("U1");
        when(groupMapper.selectByIdForUpdate("G1")).thenReturn(group);
        when(groupRoleGuard.isOwner(group, "U1")).thenReturn(true);
        when(groupRoleGuard.findActiveMemberForShare("G1", "U2")).thenReturn(member("U2"));
        when(groupRoleGuard.listAdminIdsForShare("G1")).thenReturn(List.of());
        stubNickname("U2", "小明");

        service.setAdmin("G1", "U2");

        ArgumentCaptor<GroupAdmin> captor = ArgumentCaptor.forClass(GroupAdmin.class);
        verify(groupAdminMapper).insert(captor.capture());
        assertThat(captor.getValue().getGroupId()).isEqualTo("G1");
        assertThat(captor.getValue().getUserId()).isEqualTo("U2");
        assertNotice("小明 已被群主设为管理员", "U1");
    }

    @Test
    void setAdminRejectsNonOwner() {
        Group group = normalGroup("U1");
        when(groupMapper.selectByIdForUpdate("G1")).thenReturn(group);
        loginAs("U2");
        when(groupRoleGuard.isOwner(group, "U2")).thenReturn(false);

        assertThatThrownBy(() -> service.setAdmin("G1", "U3"))
                .isInstanceOf(AppException.class)
                .hasMessage("只有群主才可以操作");
        verify(groupAdminMapper, never()).insert(any(GroupAdmin.class));
        verifyNoInteractions(channelContextUtils);
    }

    @Test
    void setAdminRejectsNonMember() {
        Group group = normalGroup("U1");
        when(groupMapper.selectByIdForUpdate("G1")).thenReturn(group);
        when(groupRoleGuard.isOwner(group, "U1")).thenReturn(true);
        when(groupRoleGuard.findActiveMemberForShare("G1", "U2")).thenReturn(null);

        assertThatThrownBy(() -> service.setAdmin("G1", "U2"))
                .isInstanceOf(AppException.class)
                .hasMessage("对方不是该群成员");
    }

    @Test
    void setAdminRejectsSixthAdmin() {
        Group group = normalGroup("U1");
        when(groupMapper.selectByIdForUpdate("G1")).thenReturn(group);
        when(groupRoleGuard.isOwner(group, "U1")).thenReturn(true);
        when(groupRoleGuard.findActiveMemberForShare("G1", "U2")).thenReturn(member("U2"));
        when(groupRoleGuard.listAdminIdsForShare("G1"))
                .thenReturn(List.of("A1", "A2", "A3", "A4", "A5"));

        assertThatThrownBy(() -> service.setAdmin("G1", "U2"))
                .isInstanceOf(AppException.class)
                .hasMessage("管理员最多 5 人");
        verify(groupAdminMapper, never()).insert(any(GroupAdmin.class));
    }

    @Test
    void setAdminExistingAdminIsIdempotentWithoutNotice() {
        Group group = normalGroup("U1");
        when(groupMapper.selectByIdForUpdate("G1")).thenReturn(group);
        when(groupRoleGuard.isOwner(group, "U1")).thenReturn(true);
        when(groupRoleGuard.findActiveMemberForShare("G1", "U2")).thenReturn(member("U2"));
        when(groupRoleGuard.listAdminIdsForShare("G1")).thenReturn(List.of("U2"));

        service.setAdmin("G1", "U2");

        verify(groupAdminMapper, never()).insert(any(GroupAdmin.class));
        verifyNoInteractions(channelContextUtils);
    }

    @Test
    void removeAdminRemovesAndNotifies() {
        Group group = normalGroup("U1");
        when(groupMapper.selectByIdForUpdate("G1")).thenReturn(group);
        when(groupRoleGuard.isOwner(group, "U1")).thenReturn(true);
        when(groupRoleGuard.listAdminIdsForShare("G1")).thenReturn(List.of("U2"));
        stubNickname("U2", "小明");

        service.removeAdmin("G1", "U2");

        verify(groupRoleGuard).deleteAdmin("G1", "U2");
        assertNotice("小明 的管理员身份已被取消", "U1");
    }

    @Test
    void removeAdminRejectsNonAdmin() {
        Group group = normalGroup("U1");
        when(groupMapper.selectByIdForUpdate("G1")).thenReturn(group);
        when(groupRoleGuard.isOwner(group, "U1")).thenReturn(true);
        when(groupRoleGuard.listAdminIdsForShare("G1")).thenReturn(List.of());

        assertThatThrownBy(() -> service.removeAdmin("G1", "U2"))
                .isInstanceOf(AppException.class)
                .hasMessage("该成员不是管理员");
        verify(groupRoleGuard, never()).deleteAdmin(anyString(), anyString());
    }

    @Test
    @SuppressWarnings("unchecked")
    void ownerKicksAdminAndCleansAdminRowBeforeBroadcast() {
        Group group = normalGroup("U1");
        when(groupMapper.selectByIdForUpdate("G1")).thenReturn(group);
        when(groupRoleGuard.isOwner(group, "U1")).thenReturn(true);
        when(groupRoleGuard.listAdminIdsForShare("G1")).thenReturn(List.of("U2"));
        when(groupRoleGuard.findActiveMemberForShare("G1", "U2")).thenReturn(member("U2"));
        stubNickname("U2", "小明");

        service.removeMember("G1", "U2");

        verify(groupRoleGuard).deleteAdmin("G1", "U2");
        verify(userContactMapper).updateUserContactStatus("U2", "G1", UserContactStatusEnum.DELETE.getStatus());
        verify(chatSessionUserMapper).deleteSessionUser("U2", "G1");
        InOrder inOrder = inOrder(channelContextUtils);
        inOrder.verify(channelContextUtils).removeFromGroup("U2", "G1");
        inOrder.verify(channelContextUtils).sendDeleteContact("U2", "G1", UserContactTypeEnum.GROUP.getType());
        ArgumentCaptor<List<ChatMessageRes>> captor = ArgumentCaptor.forClass(List.class);
        inOrder.verify(channelContextUtils).updateGroup(eq("G1"), anyString(), eq("测试群"), captor.capture());
        assertThat(captor.getValue().get(0).getMessageContent()).isEqualTo("小明 已被群主移出群聊");
        assertThat(captor.getValue().get(0).getSendUserId()).isEqualTo("U1");
    }

    @Test
    void adminKicksOrdinaryMember() {
        Group group = normalGroup("U1");
        loginAs("U3");
        when(groupMapper.selectByIdForUpdate("G1")).thenReturn(group);
        when(groupRoleGuard.isAdminForShare("G1", "U3")).thenReturn(true);
        when(groupRoleGuard.listAdminIdsForShare("G1")).thenReturn(List.of("U3"));
        when(groupRoleGuard.findActiveMemberForShare("G1", "U2")).thenReturn(member("U2"));
        stubNickname("U2", "小明");

        service.removeMember("G1", "U2");

        verify(channelContextUtils).removeFromGroup("U2", "G1");
        assertNotice("小明 已被管理员移出群聊", "U3");
    }

    @Test
    void adminCannotKickAnotherAdmin() {
        Group group = normalGroup("U1");
        loginAs("U3");
        when(groupMapper.selectByIdForUpdate("G1")).thenReturn(group);
        when(groupRoleGuard.isAdminForShare("G1", "U3")).thenReturn(true);
        when(groupRoleGuard.listAdminIdsForShare("G1")).thenReturn(List.of("U3", "U2"));

        assertThatThrownBy(() -> service.removeMember("G1", "U2"))
                .isInstanceOf(AppException.class)
                .hasMessage("管理员不能移出其他管理员");
        verify(userContactMapper, never()).updateUserContactStatus(anyString(), anyString(), anyInt());
    }

    @Test
    void adminCannotKickOwnerOrSelf() {
        Group group = normalGroup("U1");
        loginAs("U3");
        when(groupMapper.selectByIdForUpdate("G1")).thenReturn(group);
        when(groupRoleGuard.isAdminForShare("G1", "U3")).thenReturn(true);

        assertThatThrownBy(() -> service.removeMember("G1", "U1"))
                .isInstanceOf(AppException.class)
                .hasMessage("不能移出群主");
        assertThatThrownBy(() -> service.removeMember("G1", "U3"))
                .isInstanceOf(AppException.class)
                .hasMessage("不能移出自己");
    }

    @Test
    void transferOwnerUpdatesOwnerClearsTargetAdminAndNotifies() {
        Group group = normalGroup("U1");
        when(groupMapper.selectByIdForUpdate("G1")).thenReturn(group);
        when(groupRoleGuard.isOwner(group, "U1")).thenReturn(true);
        when(groupRoleGuard.findActiveMemberForShare("G1", "U2")).thenReturn(member("U2"));
        stubNickname("U2", "小明");

        service.transferOwner("G1", "U2");

        verify(groupMapper).update(isNull(), any(com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper.class));
        verify(groupRoleGuard).deleteAdmin("G1", "U2");
        assertNotice("小明 已成为新群主", "U1");
    }

    @Test
    void transferOwnerRejectsSelfAndNonMember() {
        Group group = normalGroup("U1");
        when(groupMapper.selectByIdForUpdate("G1")).thenReturn(group);
        when(groupRoleGuard.isOwner(group, "U1")).thenReturn(true);
        when(groupRoleGuard.findActiveMemberForShare("G1", "U2")).thenReturn(null);

        assertThatThrownBy(() -> service.transferOwner("G1", "U1"))
                .isInstanceOf(AppException.class)
                .hasMessage("群主不能转让给自己");
        assertThatThrownBy(() -> service.transferOwner("G1", "U2"))
                .isInstanceOf(AppException.class)
                .hasMessage("对方不是该群成员");
    }

    @Test
    void adminCanUpdateNoticeWithAdminNotice() {
        Group group = normalGroup("U1");
        loginAs("U3");
        when(groupMapper.selectByIdForUpdate("G1")).thenReturn(group);
        when(groupRoleGuard.isAdminForShare("G1", "U3")).thenReturn(true);
        UpdateGroupReq req = new UpdateGroupReq();
        req.setGroupNotice("新公告");

        service.updateGroup("G1", req);

        ArgumentCaptor<ChatMessage> captor = ArgumentCaptor.forClass(ChatMessage.class);
        verify(chatMessageMapper).insert(captor.capture());
        assertThat(captor.getValue().getMessageContent()).isEqualTo("管理员修改了群公告");
        assertNotice("管理员修改了群公告", "U3");
    }

    @Test
    void adminCannotUpdateGroupName() {
        Group group = normalGroup("U1");
        loginAs("U3");
        when(groupMapper.selectByIdForUpdate("G1")).thenReturn(group);
        when(groupRoleGuard.isAdminForShare("G1", "U3")).thenReturn(true);
        UpdateGroupReq req = new UpdateGroupReq();
        req.setGroupName("新群名");

        assertThatThrownBy(() -> service.updateGroup("G1", req))
                .isInstanceOf(AppException.class)
                .hasMessage("只有群主才可以修改群名称");
        verify(chatMessageMapper, never()).insert(any(ChatMessage.class));
    }

    @Test
    void ordinaryMemberCannotUpdateGroup() {
        Group group = normalGroup("U1");
        loginAs("U2");
        when(groupMapper.selectByIdForUpdate("G1")).thenReturn(group);
        when(groupRoleGuard.isAdminForShare("G1", "U2")).thenReturn(false);
        UpdateGroupReq req = new UpdateGroupReq();
        req.setGroupNotice("新公告");

        assertThatThrownBy(() -> service.updateGroup("G1", req))
                .isInstanceOf(AppException.class)
                .hasMessage("只有群主或管理员才可以操作");
    }
}
