package code.dream.zchat.service.impl;

import code.dream.zchat.config.AppConfigProperties;
import code.dream.zchat.entity.po.Group;
import code.dream.zchat.entity.po.User;
import code.dream.zchat.entity.req.group.CreateGroupReq;
import code.dream.zchat.entity.req.group.UpdateGroupReq;
import code.dream.zchat.exception.AppException;
import code.dream.zchat.mapper.*;
import code.dream.zchat.utils.UserContextUtils;
import code.dream.zchat.utils.FileTools;
import code.dream.zchat.websocket.utils.ChannelContextUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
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

    GroupServiceImpl service;

    @BeforeEach
    void setUp() {
        com.baomidou.mybatisplus.core.metadata.TableInfoHelper.initTableInfo(
                new org.apache.ibatis.builder.MapperBuilderAssistant(
                        new com.baomidou.mybatisplus.core.MybatisConfiguration(), ""),
                Group.class);
        service = new GroupServiceImpl(chatSessionMapper, chatSessionUserMapper, userContactMapper,
                channelContextUtils, userContactApplyMapper, appConfigProperties, chatMessageMapper,
                groupFileMapper, groupFileFolderMapper, groupFileUploadMapper);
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
    }
}
