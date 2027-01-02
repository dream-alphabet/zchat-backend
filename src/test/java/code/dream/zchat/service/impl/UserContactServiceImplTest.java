package code.dream.zchat.service.impl;

import code.dream.zchat.entity.enums.UserContactApplyStatusEnum;
import code.dream.zchat.entity.enums.GroupStatusEnum;
import code.dream.zchat.entity.enums.JoinTypeEnum;
import code.dream.zchat.entity.po.Group;
import code.dream.zchat.entity.po.User;
import code.dream.zchat.entity.po.UserContact;
import code.dream.zchat.entity.po.UserContactApply;
import code.dream.zchat.entity.req.contact.HandleApplyReq;
import code.dream.zchat.entity.req.contact.SendApplyReq;
import code.dream.zchat.entity.req.contact.UpdateContactSettingReq;
import code.dream.zchat.entity.res.contact.ContactApplyRes;
import code.dream.zchat.entity.res.contact.ContactInfoRes;
import code.dream.zchat.exception.AppException;
import code.dream.zchat.mapper.*;
import code.dream.zchat.service.IChatSessionService;
import code.dream.zchat.service.GroupRoleGuard;
import code.dream.zchat.utils.UserContextUtils;
import code.dream.zchat.websocket.utils.ChannelContextUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class UserContactServiceImplTest {

    @Mock
    UserMapper userMapper;
    @Mock
    GroupMapper groupMapper;
    @Mock
    UserContactMapper userContactMapper;
    @Mock
    UserContactApplyMapper userContactApplyMapper;
    @Mock
    ChatSessionMapper chatSessionMapper;
    @Mock
    ChatSessionUserMapper chatSessionUserMapper;
    @Mock
    ChannelContextUtils channelContextUtils;
    @Mock
    IChatSessionService chatSessionService;
    @Mock
    GroupRoleGuard groupRoleGuard;

    UserContactServiceImpl service;

    @BeforeEach
    void setUp() {
        // 初始化 MyBatis-Plus lambda 元数据缓存，纯单测环境没有 MyBatis 容器
        com.baomidou.mybatisplus.core.metadata.TableInfoHelper.initTableInfo(
                new org.apache.ibatis.builder.MapperBuilderAssistant(
                        new com.baomidou.mybatisplus.core.MybatisConfiguration(), ""),
                UserContactApply.class);
        com.baomidou.mybatisplus.core.metadata.TableInfoHelper.initTableInfo(
                new org.apache.ibatis.builder.MapperBuilderAssistant(
                        new com.baomidou.mybatisplus.core.MybatisConfiguration(), ""),
                UserContact.class);
        service = new UserContactServiceImpl(userMapper, groupMapper, userContactMapper, userContactApplyMapper,
                chatSessionMapper, chatSessionUserMapper, channelContextUtils, chatSessionService, groupRoleGuard);
        ReflectionTestUtils.setField(service, "baseMapper", userContactMapper);
    }

    @AfterEach
    void tearDown() {
        UserContextUtils.removeUser();
    }

    private void loginAs(String userId) {
        User user = new User();
        user.setUserId(userId);
        UserContextUtils.setUser(user);
    }

    // 删除联系人时 contactType 与数据库真实类型不一致，直接拒绝
    @Test
    void deleteContactWithMismatchedTypeRejected() {
        loginAs("U1");
        UserContact contact = new UserContact();
        contact.setUserId("U1");
        contact.setContactId("U2");
        contact.setContactType(0);
        contact.setStatus(1);
        when(userContactMapper.findByUserIdAndContactIdForUpdate("U1", "U2")).thenReturn(contact);

        assertThatThrownBy(() -> service.delContact("U2", 1))
                .isInstanceOf(AppException.class)
                .hasMessage("联系人类型无效");
        verifyNoInteractions(chatSessionUserMapper, channelContextUtils);
    }

    // 删除好友只清空删除方视角，保留对方历史消息和文件
    @Test
    void deleteFriendClearsOwnViewOnly() {
        loginAs("U1");
        UserContact contact = new UserContact();
        contact.setUserId("U1");
        contact.setContactId("U2");
        contact.setContactType(0);
        contact.setStatus(1);
        when(userContactMapper.findByUserIdAndContactId("U1", "U2")).thenReturn(contact);

        service.delContact("U2", 0);

        verify(chatSessionUserMapper).clearSessionUser(eq("U1"), eq("U2"), anyLong());
        verify(chatSessionUserMapper, never()).deleteSessionUser(anyString(), anyString());
        verify(chatSessionMapper, never()).deleteById(anyString());
        verify(userContactMapper).updateUserContactStatus("U2", "U1",
                code.dream.zchat.entity.enums.UserContactStatusEnum.BE_DELETED.getStatus());
        verify(channelContextUtils).sendDeleteContact("U1", "U2", 0);
        verify(channelContextUtils, never()).sendDeleteContact("U2", "U1", 0);
    }

    // 并发下第二轮条件更新影响 0 行，应报“申请已被处理”，不会重复加好友
    // 被对方删除(BE_DELETED)的用户可以移除自己的只读历史会话，但不再反向覆盖对方状态
    @Test
    void beDeletedUserCanHideHistoryOnly() {
        loginAs("U1");
        UserContact contact = new UserContact();
        contact.setUserId("U1");
        contact.setContactId("U2");
        contact.setContactType(0);
        contact.setStatus(code.dream.zchat.entity.enums.UserContactStatusEnum.BE_DELETED.getStatus());
        when(userContactMapper.findByUserIdAndContactId("U1", "U2")).thenReturn(contact);

        service.delContact("U2", 0);

        verify(chatSessionUserMapper).clearSessionUser(eq("U1"), eq("U2"), anyLong());
        verify(userContactMapper).updateUserContactStatus("U1", "U2",
                code.dream.zchat.entity.enums.UserContactStatusEnum.DELETE.getStatus());
        verify(userContactMapper, never()).updateUserContactStatus(eq("U2"), eq("U1"), org.mockito.ArgumentMatchers.anyInt());
        verify(channelContextUtils).sendDeleteContact("U1", "U2", 0);
    }

    @Test
    void handleApplyConcurrentSecondUpdateRejected() {
        loginAs("U2");
        UserContactApply apply = new UserContactApply();
        apply.setApplyId(1);
        apply.setApplyUserId("U1");
        apply.setReceiveUserId("U2");
        apply.setContactType(0);
        apply.setContactId("U2");
        apply.setStatus(UserContactApplyStatusEnum.WAIT_HANDLE.getStatus());
        when(userContactApplyMapper.selectById(1)).thenReturn(apply);
        when(userContactApplyMapper.update(any())).thenReturn(0);

        HandleApplyReq req = new HandleApplyReq();
        req.setApplyId(1);
        req.setStatus(UserContactApplyStatusEnum.AGREE.getStatus());

        assertThatThrownBy(() -> service.handleApply(req))
                .isInstanceOf(AppException.class)
                .hasMessage("申请已被处理");
        verifyNoInteractions(chatSessionUserMapper, chatSessionService);
    }

    // 同意入群申请时群已解散：锁群校验失败，不更新申请也不加联系人
    @Test
    void handleGroupApplyAfterDissolveRejected() {
        loginAs("U2");
        UserContactApply apply = new UserContactApply();
        apply.setApplyId(2);
        apply.setApplyUserId("U1");
        apply.setReceiveUserId("U2");
        apply.setContactType(1);
        apply.setContactId("G1");
        apply.setStatus(UserContactApplyStatusEnum.WAIT_HANDLE.getStatus());
        when(userContactApplyMapper.selectById(2)).thenReturn(apply);
        code.dream.zchat.entity.po.Group group = new code.dream.zchat.entity.po.Group();
        group.setGroupId("G1");
        group.setStatus(code.dream.zchat.entity.enums.GroupStatusEnum.DISSOLVE.getStatus());
        when(groupMapper.selectByIdForUpdate("G1")).thenReturn(group);
        HandleApplyReq req = new HandleApplyReq();
        req.setApplyId(2);
        req.setStatus(UserContactApplyStatusEnum.AGREE.getStatus());

        assertThatThrownBy(() -> service.handleApply(req))
                .isInstanceOf(AppException.class)
                .hasMessage("群聊已解散");
        verify(userContactApplyMapper, never()).update(any());
        verifyNoInteractions(chatSessionUserMapper, chatSessionService);
    }

    // 群主不能通过删除联系人退群，否则群会变成没有群主的孤立群
    @Test
    void groupOwnerCannotLeaveByDeletingContact() {
        loginAs("U1");
        UserContact contact = new UserContact();
        contact.setUserId("U1");
        contact.setContactId("G1");
        contact.setContactType(1);
        contact.setStatus(1);
        when(userContactMapper.findByUserIdAndContactIdForUpdate("U1", "G1")).thenReturn(contact);
        code.dream.zchat.entity.po.Group group = new code.dream.zchat.entity.po.Group();
        group.setGroupId("G1");
        group.setGroupOwnerId("U1");
        group.setStatus(code.dream.zchat.entity.enums.GroupStatusEnum.NORMAL.getStatus());
        when(groupMapper.selectByIdForUpdate("G1")).thenReturn(group);

        assertThatThrownBy(() -> service.delContact("G1", 1))
                .isInstanceOf(AppException.class)
                .hasMessage("请先解散群聊");
        verifyNoInteractions(chatSessionUserMapper, channelContextUtils);
    }

    // 直接加入/申请路径也要锁群行，已解散的群不能再留下申请
    @Test
    void sendApplyAfterDissolveRejectedWithLock() {
        loginAs("U1");
        code.dream.zchat.entity.po.Group group = new code.dream.zchat.entity.po.Group();
        group.setGroupId("G1");
        group.setStatus(code.dream.zchat.entity.enums.GroupStatusEnum.DISSOLVE.getStatus());
        when(groupMapper.selectByIdForUpdate("G1")).thenReturn(group);
        SendApplyReq req = new SendApplyReq();
        req.setContactId("G1");
        req.setApplyInfo("hi");

        assertThatThrownBy(() -> service.sendApply(req))
                .isInstanceOf(AppException.class)
                .hasMessage("群聊已解散");
        verify(groupMapper).selectByIdForUpdate("G1");
        verify(userContactApplyMapper, never()).insert(any(UserContactApply.class));
    }

    // 按邮箱搜索进入联系人信息时，返回真实 userId 供后续加好友使用
    @Test
    void contactInfoResolvesEmailToUserId() {
        loginAs("U1");
        User target = new User();
        target.setUserId("U2");
        target.setNickname("n");
        when(userMapper.findByEmailOrUserId("a@b.com")).thenReturn(target);
        when(userContactMapper.findByUserIdAndContactId("U1", "U2")).thenReturn(null);

        ContactInfoRes res = service.getContactInfo("a@b.com");

        assertThat(res.getContactId()).isEqualTo("U2");
    }

    @Test
    void nonFriendContactInfoHidesSessionAndProfile() {
        loginAs("U1");
        User target = new User();
        target.setUserId("U2");
        target.setNickname("陌生人");
        target.setGender(1);
        target.setPersonDesc("secret");
        when(userMapper.findByEmailOrUserId("U2")).thenReturn(target);
        when(userContactMapper.findByUserIdAndContactId("U1", "U2")).thenReturn(null);

        ContactInfoRes res = service.getContactInfo("U2");

        assertThat(res.getContactId()).isEqualTo("U2");
        assertThat(res.getContactName()).isEqualTo("陌生人");
        assertThat(res.getContactStatus()).isEqualTo(0);
        assertThat(res.getGender()).isNull();
        assertThat(res.getPersonDesc()).isNull();
        assertThat(res.getSessionId()).isNull();
    }

    @Test
    void nonMemberGroupInfoHidesMemberCountAndSession() {
        loginAs("U1");
        Group group = new Group();
        group.setGroupId("G1");
        group.setGroupName("测试群");
        group.setStatus(GroupStatusEnum.NORMAL.getStatus());
        when(groupMapper.selectById("G1")).thenReturn(group);
        when(userContactMapper.findByUserIdAndContactId("U1", "G1")).thenReturn(null);

        ContactInfoRes res = service.getContactInfo("G1");

        assertThat(res.getContactName()).isEqualTo("测试群");
        assertThat(res.getMemberCount()).isNull();
        assertThat(res.getGroupStatus()).isNull();
        assertThat(res.getSessionId()).isNull();
        verify(userContactMapper, never()).selectCount(any());
    }

    @Test
    void dissolvedGroupInfoIsHiddenFromNonMember() {
        loginAs("U1");
        Group group = new Group();
        group.setGroupId("G1");
        group.setGroupName("已解散群");
        group.setStatus(GroupStatusEnum.DISSOLVE.getStatus());
        when(groupMapper.selectById("G1")).thenReturn(group);
        when(userContactMapper.findByUserIdAndContactId("U1", "G1")).thenReturn(null);

        assertThat(service.getContactInfo("G1")).isNull();
    }

    @Test
    void memberGroupInfoKeepsMemberCountAndSession() {
        loginAs("U1");
        Group group = new Group();
        group.setGroupId("G1");
        group.setGroupName("测试群");
        group.setStatus(GroupStatusEnum.NORMAL.getStatus());
        UserContact member = new UserContact();
        member.setUserId("U1");
        member.setContactId("G1");
        member.setContactType(1);
        member.setStatus(1);
        member.setRemark("我的群");
        when(groupMapper.selectById("G1")).thenReturn(group);
        when(userContactMapper.findByUserIdAndContactId("U1", "G1")).thenReturn(member);
        when(userContactMapper.selectCount(any())).thenReturn(2L);

        ContactInfoRes res = service.getContactInfo("G1");

        assertThat(res.getContactName()).isEqualTo("我的群");
        assertThat(res.getMemberCount()).isEqualTo(2);
        assertThat(res.getGroupStatus()).isEqualTo(GroupStatusEnum.NORMAL.getStatus());
        assertThat(res.getSessionId()).isNotBlank();
    }

    // 对方允许直接添加时，申请里填写的备注和朋友圈权限也要落到新关系上
    @Test
    void directAddKeepsApplyRemarkAndPermission() {
        loginAs("U1");
        User target = new User();
        target.setUserId("U2");
        target.setJoinType(0);
        when(userMapper.selectById("U2")).thenReturn(target);
        when(userContactMapper.update(any(com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper.class)))
                .thenReturn(0);
        SendApplyReq req = new SendApplyReq();
        req.setContactId("U2");
        req.setApplyRemark("同事");
        req.setApplyPermission(1);

        service.sendApply(req);

        org.mockito.ArgumentCaptor<UserContact> captor = org.mockito.ArgumentCaptor.forClass(UserContact.class);
        verify(userContactMapper, times(2)).insert(captor.capture());
        assertThat(captor.getAllValues().get(0).getRemark()).isEqualTo("同事");
        assertThat(captor.getAllValues().get(0).getPermission()).isEqualTo(1);
    }

    // 发送好友申请：推送必须注册到事务提交后，提交前不能推给接收方
    @Test
    void sendApplyPushesOnlyAfterCommit() {
        loginAs("U1");
        User target = new User();
        target.setUserId("U2");
        target.setJoinType(1);
        when(userMapper.selectById("U2")).thenReturn(target);
        UserContactApply exist = new UserContactApply();
        exist.setApplyId(5);
        exist.setStatus(UserContactApplyStatusEnum.REJECT.getStatus());
        when(userContactApplyMapper.selectOne(any())).thenReturn(exist);
        ContactApplyRes res = new ContactApplyRes();
        res.setContactType(0);
        res.setReceiveUserId("U2");
        when(userContactApplyMapper.getContactApplyById(5)).thenReturn(res);
        SendApplyReq req = new SendApplyReq();
        req.setContactId("U2");
        req.setApplyInfo("hi");

        org.springframework.transaction.support.TransactionSynchronizationManager.initSynchronization();
        try {
            service.sendApply(req);
            verify(channelContextUtils, never()).sendContactApply(any(), any());
            for (org.springframework.transaction.support.TransactionSynchronization sync :
                    org.springframework.transaction.support.TransactionSynchronizationManager.getSynchronizations()) {
                sync.afterCommit();
            }
            verify(channelContextUtils).sendContactApply(eq(res), eq(java.util.List.of("U2")));
        } finally {
            org.springframework.transaction.support.TransactionSynchronizationManager.clearSynchronization();
        }
    }

    // 并发重复申请撞唯一键后必须用当前读拿并发记录再更新，而不是返回 400
    @Test
    void concurrentDuplicateSendApplyUpdatesExistingRow() {
        loginAs("U1");
        User target = new User();
        target.setUserId("U2");
        target.setJoinType(1);
        when(userMapper.selectById("U2")).thenReturn(target);
        when(userContactApplyMapper.selectOne(any())).thenReturn(null);
        when(userContactApplyMapper.insert(any(UserContactApply.class)))
                .thenThrow(new org.springframework.dao.DuplicateKeyException("dup"));
        UserContactApply concurrent = new UserContactApply();
        concurrent.setApplyId(7);
        concurrent.setApplyUserId("U1");
        concurrent.setContactId("U2");
        concurrent.setStatus(UserContactApplyStatusEnum.WAIT_HANDLE.getStatus());
        when(userContactApplyMapper.selectByApplyUserAndContactForUpdate("U1", "U2"))
                .thenReturn(concurrent);
        when(userContactApplyMapper.update(any())).thenReturn(1);
        SendApplyReq req = new SendApplyReq();
        req.setContactId("U2");
        req.setApplyInfo("hi");

        assertThat(service.sendApply(req)).isEqualTo(1);

        verify(userContactApplyMapper).selectByApplyUserAndContactForUpdate("U1", "U2");
        verify(userContactApplyMapper).update(any());
    }

    // 重新加好友时把两边状态都恢复为 FRIEND，避免旧行停在 DELETE/BE_DELETED 导致单边不可发
    @Test
    void readdFriendResetsBothSidesToFriend() {
        loginAs("U1");
        User target = new User();
        target.setUserId("U2");
        target.setJoinType(0);
        when(userMapper.selectById("U2")).thenReturn(target);
        when(userContactMapper.update(any(com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper.class)))
                .thenReturn(0);
        SendApplyReq req = new SendApplyReq();
        req.setContactId("U2");

        service.sendApply(req);

        // 双方各 upsertContact 一次，均恢复为好友
        org.mockito.ArgumentCaptor<com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<UserContact>>
                captor = org.mockito.ArgumentCaptor.forClass(com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper.class);
        verify(userContactMapper, times(2)).update(captor.capture());
        assertThat(captor.getAllValues()).hasSize(2);
        for (var wrapper : captor.getAllValues()) {
            assertThat(String.valueOf(wrapper.getSqlSet())).contains("status").contains("create_time");
            assertThat(wrapper.getParamNameValuePairs().values()).contains(1);
        }
    }

    // 收紧“仅聊天”权限后必须清理对方的文件鉴权缓存
    @Test
    void updateSettingPermissionChangeEvictsContactFileCache() {
        loginAs("U1");
        UserContact contact = new UserContact();
        contact.setUserId("U1");
        contact.setContactId("U2");
        contact.setContactType(0);
        contact.setStatus(1);
        when(userContactMapper.findByUserIdAndContactId("U1", "U2")).thenReturn(contact);
        UpdateContactSettingReq req = new UpdateContactSettingReq();
        req.setContactId("U2");
        req.setPermission(1);

        try (MockedStatic<code.dream.zchat.controller.FileController> mocked =
                     mockStatic(code.dream.zchat.controller.FileController.class)) {
            service.updateSetting(req);

            mocked.verify(() -> code.dream.zchat.controller.FileController.evictUser("U2"));
        }
        verify(userContactMapper).update(any(), any());
    }

    @Test
    void blockFriendKeepsSessionsAndUpdatesBothSides() {
        loginAs("U1");
        User target = new User();
        target.setUserId("U2");
        when(userMapper.selectById("U2")).thenReturn(target);
        when(userContactMapper.findByUserIdAndContactIdForUpdate("U1", "U2"))
                .thenReturn(contactRow("U1", "U2", 0, 1));
        when(userContactMapper.findByUserIdAndContactIdForUpdate("U2", "U1"))
                .thenReturn(contactRow("U2", "U1", 0, 1));

        service.blockContact("U2");

        verify(userContactMapper).updateUserContactStatus("U1", "U2", 4);
        verify(userContactMapper).updateUserContactStatus("U2", "U1", 5);
        verify(channelContextUtils).sendContactStatusUpdate("U1", "U2", 4);
        verify(channelContextUtils).sendContactStatusUpdate("U2", "U1", 5);
        verify(chatSessionService).endActiveCallOnBlock("U1", "U2");
        verifyNoInteractions(chatSessionUserMapper, chatSessionMapper);
    }

    @Test
    void blockedUserCannotBlockBack() {
        loginAs("U2");
        User target = new User();
        target.setUserId("U1");
        when(userMapper.selectById("U1")).thenReturn(target);
        when(userContactMapper.findByUserIdAndContactIdForUpdate("U2", "U1"))
                .thenReturn(contactRow("U2", "U1", 0, 5));
        when(userContactMapper.findByUserIdAndContactIdForUpdate("U1", "U2"))
                .thenReturn(contactRow("U1", "U2", 0, 4));

        assertThatThrownBy(() -> service.blockContact("U1"))
                .isInstanceOf(AppException.class)
                .hasMessage("对方已将你拉黑");
        verify(userContactMapper, never()).updateUserContactStatus(anyString(), anyString(), anyInt());
    }

    @Test
    void unblockRestoresBothSidesToFriend() {
        loginAs("U1");
        when(userContactMapper.findByUserIdAndContactIdForUpdate("U1", "U2"))
                .thenReturn(contactRow("U1", "U2", 0, 4));
        when(userContactMapper.findByUserIdAndContactIdForUpdate("U2", "U1"))
                .thenReturn(contactRow("U2", "U1", 0, 5));

        service.unblockContact("U2");

        verify(userContactMapper).updateUserContactStatus("U1", "U2", 1);
        verify(userContactMapper).updateUserContactStatus("U2", "U1", 1);
        verify(channelContextUtils).sendContactStatusUpdate("U1", "U2", 1);
        verify(channelContextUtils).sendContactStatusUpdate("U2", "U1", 1);
    }

    @Test
    void unblockWithoutBlockRejected() {
        loginAs("U1");
        when(userContactMapper.findByUserIdAndContactIdForUpdate("U1", "U2"))
                .thenReturn(contactRow("U1", "U2", 0, 1));
        when(userContactMapper.findByUserIdAndContactIdForUpdate("U2", "U1"))
                .thenReturn(contactRow("U2", "U1", 0, 1));

        assertThatThrownBy(() -> service.unblockContact("U2"))
                .isInstanceOf(AppException.class)
                .hasMessage("你尚未拉黑对方");
        verify(userContactMapper, never()).updateUserContactStatus(anyString(), anyString(), anyInt());
    }

    @Test
    void blockNonFriendRejected() {
        loginAs("U1");
        User target = new User();
        target.setUserId("U2");
        when(userMapper.selectById("U2")).thenReturn(target);
        when(userContactMapper.findByUserIdAndContactIdForUpdate("U1", "U2"))
                .thenReturn(contactRow("U1", "U2", 0, 1));
        when(userContactMapper.findByUserIdAndContactIdForUpdate("U2", "U1"))
                .thenReturn(contactRow("U2", "U1", 0, 3));

        assertThatThrownBy(() -> service.blockContact("U2"))
                .isInstanceOf(AppException.class)
                .hasMessage("只能拉黑好友");
        verify(userContactMapper, never()).updateUserContactStatus(anyString(), anyString(), anyInt());
    }

    @Test
    void blacklistReturnsBlockedUsers() {
        loginAs("U1");
        List<code.dream.zchat.entity.res.contact.UserContactRes> blocked = List.of(
                contactRes("U1", "U2", 4));
        when(userContactMapper.getBlockedUserList("U1")).thenReturn(blocked);

        assertThat(service.getBlacklist()).isEqualTo(blocked);
    }

    @Test
    void blockedContactInfoKeepsFriendDetailsButHidesMoments() {
        loginAs("U1");
        User target = new User();
        target.setUserId("U2");
        target.setNickname("昵称");
        target.setGender(1);
        target.setPersonDesc("签名");
        when(userMapper.findByEmailOrUserId("U2")).thenReturn(target);
        UserContact contact = contactRow("U1", "U2", 0, 4);
        contact.setRemark("备注");
        contact.setDisturb(1);
        contact.setPermission(0);
        when(userContactMapper.findByUserIdAndContactId("U1", "U2")).thenReturn(contact);
        when(userContactMapper.findByUserIdAndContactId("U2", "U1"))
                .thenReturn(contactRow("U2", "U1", 0, 5));

        ContactInfoRes res = service.getContactInfo("U2");

        assertThat(res.getContactStatus()).isEqualTo(4);
        assertThat(res.getContactName()).isEqualTo("备注");
        assertThat(res.getDisturb()).isEqualTo(1);
        assertThat(res.getPersonDesc()).isEqualTo("签名");
        assertThat(res.getCanViewMoments()).isFalse();
    }

    @Test
    void groupMemberLeaveLocksGroupAndDeletesAdminRole() {
        loginAs("U1");
        Group group = new Group();
        group.setGroupId("G1");
        group.setGroupOwnerId("U2");
        group.setStatus(GroupStatusEnum.NORMAL.getStatus());
        when(groupMapper.selectByIdForUpdate("G1")).thenReturn(group);
        when(userContactMapper.findByUserIdAndContactIdForUpdate("U1", "G1"))
                .thenReturn(contactRow("U1", "G1", 1, 1));

        service.delContact("G1", 1);

        verify(groupMapper).selectByIdForUpdate("G1");
        verify(groupRoleGuard).deleteAdmin("G1", "U1");
        verify(userContactMapper).updateUserContactStatus("U1", "G1",
                code.dream.zchat.entity.enums.UserContactStatusEnum.DELETE.getStatus());
        verify(channelContextUtils).removeFromGroup("U1", "G1");
        verify(channelContextUtils).sendDeleteContact("U1", "G1", 1);
    }

    @Test
    void directGroupJoinClearsStaleAdminRole() {
        loginAs("U1");
        Group group = new Group();
        group.setGroupId("G1");
        group.setGroupOwnerId("U2");
        group.setJoinType(JoinTypeEnum.DIRECT_ADD.getType());
        group.setStatus(GroupStatusEnum.NORMAL.getStatus());
        when(groupMapper.selectByIdForUpdate("G1")).thenReturn(group);
        when(userContactMapper.findByUserIdAndContactId("U1", "G1")).thenReturn(null);
        User applicant = new User();
        applicant.setUserId("U1");
        applicant.setNickname("申请人");
        when(userMapper.selectById("U1")).thenReturn(applicant);
        SendApplyReq req = new SendApplyReq();
        req.setContactId("G1");

        assertThat(service.sendApply(req)).isEqualTo(JoinTypeEnum.DIRECT_ADD.getType());

        verify(groupRoleGuard).deleteAdmin("G1", "U1");
    }

    @Test
    void handleGroupApplyAgreeClearsStaleAdminRole() {
        loginAs("U1");
        Group group = new Group();
        group.setGroupId("G1");
        group.setGroupOwnerId("U1");
        group.setStatus(GroupStatusEnum.NORMAL.getStatus());
        UserContactApply apply = new UserContactApply();
        apply.setApplyId(7);
        apply.setApplyUserId("U5");
        apply.setContactId("G1");
        apply.setContactType(1);
        apply.setReceiveUserId("U1");
        apply.setStatus(UserContactApplyStatusEnum.WAIT_HANDLE.getStatus());
        when(userContactApplyMapper.selectById(7)).thenReturn(apply);
        when(groupMapper.selectByIdForUpdate("G1")).thenReturn(group);
        when(groupRoleGuard.isOwner(group, "U1")).thenReturn(true);
        when(userContactApplyMapper.update(any())).thenReturn(1);
        User applicant = new User();
        applicant.setUserId("U5");
        applicant.setNickname("申请人");
        when(userMapper.selectById("U5")).thenReturn(applicant);
        HandleApplyReq req = new HandleApplyReq();
        req.setApplyId(7);
        req.setStatus(UserContactApplyStatusEnum.AGREE.getStatus());

        service.handleApply(req);

        verify(userContactApplyMapper).update(any());
        verify(groupRoleGuard).deleteAdmin("G1", "U5");
        verify(chatSessionUserMapper).upsertSessionUser(eq("U5"), eq("G1"), anyString());
    }

    @Test
    void groupApplyNotifiesOwnerAndActiveAdmins() {
        loginAs("U1");
        Group group = new Group();
        group.setGroupId("G1");
        group.setGroupOwnerId("U2");
        group.setJoinType(JoinTypeEnum.NEED_CHECK.getType());
        group.setStatus(GroupStatusEnum.NORMAL.getStatus());
        when(groupMapper.selectByIdForUpdate("G1")).thenReturn(group);
        when(userContactMapper.findByUserIdAndContactId("U1", "G1")).thenReturn(null);
        when(userContactApplyMapper.selectByApplyUserAndContactForUpdate("U1", "G1")).thenReturn(null);
        when(userContactApplyMapper.insert(any(UserContactApply.class))).thenReturn(1);
        ContactApplyRes res = new ContactApplyRes();
        res.setContactType(1);
        res.setContactId("G1");
        res.setReceiveUserId("U2");
        res.setApplyUserId("U1");
        when(userContactApplyMapper.getContactApplyById(any())).thenReturn(res);
        when(groupRoleGuard.listAdminIdsForShare("G1")).thenReturn(List.of("U2", "U3", "U4"));
        SendApplyReq req = new SendApplyReq();
        req.setContactId("G1");
        req.setApplyInfo("hi");

        assertThat(service.sendApply(req)).isEqualTo(JoinTypeEnum.NEED_CHECK.getType());

        verify(channelContextUtils).sendContactApply(eq(res), eq(List.of("U2", "U3", "U4")));
        verify(userContactApplyMapper).selectByApplyUserAndContactForUpdate("U1", "G1");
        verify(userContactApplyMapper, never()).selectOne(any());
    }

    @Test
    void reappliedGroupApplyNotifiesCurrentOwnerAndAdminsNotHistoricalReceiver() {
        loginAs("U1");
        Group group = new Group();
        group.setGroupId("G1");
        group.setGroupOwnerId("U2");
        group.setJoinType(JoinTypeEnum.NEED_CHECK.getType());
        group.setStatus(GroupStatusEnum.NORMAL.getStatus());
        when(groupMapper.selectByIdForUpdate("G1")).thenReturn(group);
        when(userContactMapper.findByUserIdAndContactId("U1", "G1")).thenReturn(null);
        UserContactApply exist = new UserContactApply();
        exist.setApplyId(9);
        exist.setApplyUserId("U1");
        exist.setContactId("G1");
        exist.setContactType(1);
        exist.setReceiveUserId("U3");
        exist.setStatus(UserContactApplyStatusEnum.REJECT.getStatus());
        when(userContactApplyMapper.selectByApplyUserAndContactForUpdate("U1", "G1")).thenReturn(exist);
        when(userContactApplyMapper.update(any())).thenReturn(1);
        ContactApplyRes res = new ContactApplyRes();
        res.setContactType(1);
        res.setContactId("G1");
        res.setReceiveUserId("U3");
        res.setApplyUserId("U1");
        when(userContactApplyMapper.getContactApplyById(9)).thenReturn(res);
        when(groupRoleGuard.listAdminIdsForShare("G1")).thenReturn(List.of("U4"));
        SendApplyReq req = new SendApplyReq();
        req.setContactId("G1");
        req.setApplyInfo("hi again");

        assertThat(service.sendApply(req)).isEqualTo(JoinTypeEnum.NEED_CHECK.getType());

        verify(channelContextUtils).sendContactApply(eq(res), eq(List.of("U2", "U4")));
    }

    @Test
    void groupSendApplyUsesCurrentReadForMembershipAfterGroupLock() {
        loginAs("U1");
        Group group = new Group();
        group.setGroupId("G1");
        group.setGroupOwnerId("U2");
        group.setJoinType(JoinTypeEnum.NEED_CHECK.getType());
        group.setStatus(GroupStatusEnum.NORMAL.getStatus());
        when(groupMapper.selectByIdForUpdate("G1")).thenReturn(group);
        when(userContactMapper.findByUserIdAndContactId("U1", "G1")).thenReturn(null);
        when(userContactMapper.findByUserIdAndContactIdForUpdate("U1", "G1")).thenReturn(contactRow("U1", "G1", 1, 1));
        SendApplyReq req = new SendApplyReq();
        req.setContactId("G1");

        assertThatThrownBy(() -> service.sendApply(req))
                .isInstanceOf(AppException.class)
                .hasMessage("已经添加为好友");

        verify(userContactMapper).findByUserIdAndContactIdForUpdate("U1", "G1");
        verify(userContactApplyMapper, never()).insert(any(UserContactApply.class));
    }

    @Test
    void transferredOldOwnerCannotHandleGroupApplyEvenIfReceiveUserIdMatches() {
        loginAs("U1");
        UserContactApply apply = new UserContactApply();
        apply.setApplyId(3);
        apply.setApplyUserId("U5");
        apply.setContactId("G1");
        apply.setContactType(1);
        apply.setReceiveUserId("U1");
        apply.setStatus(UserContactApplyStatusEnum.WAIT_HANDLE.getStatus());
        when(userContactApplyMapper.selectById(3)).thenReturn(apply);
        Group group = new Group();
        group.setGroupId("G1");
        group.setGroupOwnerId("U3");
        group.setStatus(GroupStatusEnum.NORMAL.getStatus());
        when(groupMapper.selectByIdForUpdate("G1")).thenReturn(group);
        when(groupRoleGuard.isOwner(group, "U1")).thenReturn(false);
        when(groupRoleGuard.isAdminForShare("G1", "U1")).thenReturn(false);
        HandleApplyReq req = new HandleApplyReq();
        req.setApplyId(3);
        req.setStatus(UserContactApplyStatusEnum.REJECT.getStatus());

        assertThatThrownBy(() -> service.handleApply(req))
                .isInstanceOf(AppException.class)
                .hasMessage("您无权处理该申请");
        verify(groupMapper).selectByIdForUpdate("G1");
        verify(userContactApplyMapper, never()).update(any());
    }

    @Test
    void newOwnerCanHandleGroupApplyAddressedToOldOwner() {
        loginAs("U3");
        UserContactApply apply = new UserContactApply();
        apply.setApplyId(3);
        apply.setApplyUserId("U5");
        apply.setContactId("G1");
        apply.setContactType(1);
        apply.setReceiveUserId("U1");
        apply.setStatus(UserContactApplyStatusEnum.WAIT_HANDLE.getStatus());
        when(userContactApplyMapper.selectById(3)).thenReturn(apply);
        Group group = new Group();
        group.setGroupId("G1");
        group.setGroupOwnerId("U3");
        group.setStatus(GroupStatusEnum.NORMAL.getStatus());
        when(groupMapper.selectByIdForUpdate("G1")).thenReturn(group);
        when(groupRoleGuard.isOwner(group, "U3")).thenReturn(true);
        when(userContactApplyMapper.update(any())).thenReturn(1);
        HandleApplyReq req = new HandleApplyReq();
        req.setApplyId(3);
        req.setStatus(UserContactApplyStatusEnum.REJECT.getStatus());

        service.handleApply(req);

        verify(userContactApplyMapper).update(any());
    }

    @Test
    void adminCanHandleGroupApplyAddressedToOwner() {
        loginAs("U2");
        UserContactApply apply = new UserContactApply();
        apply.setApplyId(3);
        apply.setApplyUserId("U5");
        apply.setContactId("G1");
        apply.setContactType(1);
        apply.setReceiveUserId("U1");
        apply.setStatus(UserContactApplyStatusEnum.WAIT_HANDLE.getStatus());
        when(userContactApplyMapper.selectById(3)).thenReturn(apply);
        Group group = new Group();
        group.setGroupId("G1");
        group.setGroupOwnerId("U1");
        group.setStatus(GroupStatusEnum.NORMAL.getStatus());
        when(groupMapper.selectByIdForUpdate("G1")).thenReturn(group);
        when(groupRoleGuard.isOwner(group, "U2")).thenReturn(false);
        when(groupRoleGuard.isAdminForShare("G1", "U2")).thenReturn(true);
        when(userContactApplyMapper.update(any())).thenReturn(1);
        HandleApplyReq req = new HandleApplyReq();
        req.setApplyId(3);
        req.setStatus(UserContactApplyStatusEnum.REJECT.getStatus());

        service.handleApply(req);

        verify(userContactApplyMapper).update(any());
    }

    @Test
    void ordinaryMemberCannotHandleGroupApply() {
        loginAs("U2");
        UserContactApply apply = new UserContactApply();
        apply.setApplyId(3);
        apply.setApplyUserId("U5");
        apply.setContactId("G1");
        apply.setContactType(1);
        apply.setReceiveUserId("U1");
        apply.setStatus(UserContactApplyStatusEnum.WAIT_HANDLE.getStatus());
        when(userContactApplyMapper.selectById(3)).thenReturn(apply);
        Group group = new Group();
        group.setGroupId("G1");
        group.setGroupOwnerId("U1");
        group.setStatus(GroupStatusEnum.NORMAL.getStatus());
        when(groupMapper.selectByIdForUpdate("G1")).thenReturn(group);
        when(groupRoleGuard.isOwner(group, "U2")).thenReturn(false);
        when(groupRoleGuard.isAdminForShare("G1", "U2")).thenReturn(false);
        HandleApplyReq req = new HandleApplyReq();
        req.setApplyId(3);
        req.setStatus(UserContactApplyStatusEnum.REJECT.getStatus());

        assertThatThrownBy(() -> service.handleApply(req))
                .isInstanceOf(AppException.class)
                .hasMessage("您无权处理该申请");
        verify(userContactApplyMapper, never()).update(any());
    }

    private UserContact contactRow(String userId, String contactId, int contactType, int status) {
        UserContact contact = new UserContact();
        contact.setUserId(userId);
        contact.setContactId(contactId);
        contact.setContactType(contactType);
        contact.setStatus(status);
        return contact;
    }

    private code.dream.zchat.entity.res.contact.UserContactRes contactRes(
            String userId, String contactId, int status) {
        code.dream.zchat.entity.res.contact.UserContactRes res =
                new code.dream.zchat.entity.res.contact.UserContactRes();
        res.setUserId(userId);
        res.setContactId(contactId);
        res.setContactType(0);
        res.setStatus(status);
        return res;
    }
}
