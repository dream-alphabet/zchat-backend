package code.dream.zchat.service.impl;

import code.dream.zchat.collector.ChatMessageMetricsCollector;
import code.dream.zchat.entity.enums.GroupStatusEnum;
import code.dream.zchat.entity.enums.MessageStatusEnum;
import code.dream.zchat.entity.enums.MessageTypeEnum;
import code.dream.zchat.entity.po.ChatMessage;
import code.dream.zchat.entity.po.ChatSessionUser;
import code.dream.zchat.entity.po.Group;
import code.dream.zchat.entity.po.User;
import code.dream.zchat.entity.po.UserContact;
import code.dream.zchat.entity.req.chat.GetMsgListReq;
import code.dream.zchat.entity.req.chat.ShareMsgReq;
import code.dream.zchat.exception.AppException;
import code.dream.zchat.mapper.*;
import code.dream.zchat.service.ai.IAiRobotService;
import code.dream.zchat.utils.UserContextUtils;
import code.dream.zchat.websocket.utils.ChannelContextUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ChatMessageServiceImplTest {

    @Mock
    ChatMessageMapper chatMessageMapper;
    @Mock
    UserContactMapper userContactMapper;
    @Mock
    ChatSessionUserMapper chatSessionUserMapper;
    @Mock
    ChatSessionMapper chatSessionMapper;
    @Mock
    ChannelContextUtils channelContextUtils;
    @Mock
    ChatMessageMetricsCollector chatMessageMetricsCollector;
    @Mock
    GroupMapper groupMapper;
    @Mock
    ObjectProvider<IAiRobotService> aiRobotServiceProvider;

    ChatMessageServiceImpl service;

    @BeforeEach
    void setUp() {
        // 初始化 MyBatis-Plus lambda 元数据缓存，纯单测环境没有 MyBatis 容器
        org.apache.ibatis.builder.MapperBuilderAssistant assistant =
                new org.apache.ibatis.builder.MapperBuilderAssistant(
                        new com.baomidou.mybatisplus.core.MybatisConfiguration(), "");
        com.baomidou.mybatisplus.core.metadata.TableInfoHelper.initTableInfo(assistant,
                code.dream.zchat.entity.po.ChatMessage.class);
        com.baomidou.mybatisplus.core.metadata.TableInfoHelper.initTableInfo(assistant,
                code.dream.zchat.entity.po.ChatSession.class);
        service = new ChatMessageServiceImpl(chatMessageMapper, userContactMapper, chatSessionUserMapper,
                chatSessionMapper, channelContextUtils, chatMessageMetricsCollector, groupMapper,
                aiRobotServiceProvider);
        ReflectionTestUtils.setField(service, "baseMapper", chatMessageMapper);
        User user = new User();
        user.setUserId("U1");
        user.setNickname("u1");
        UserContextUtils.setUser(user);
        lenient().when(chatMessageMapper.selectByIdForUpdate(1L)).thenReturn(sentMessage());
    }

    @AfterEach
    void tearDown() {
        UserContextUtils.removeUser();
    }

    private ChatMessage sentMessage() {
        ChatMessage message = new ChatMessage();
        message.setMessageId(1L);
        message.setSessionId("s0");
        message.setMessageType(MessageTypeEnum.TEXT.getType());
        message.setMessageContent("hi");
        message.setSendUserId("U1");
        message.setStatus(MessageStatusEnum.SENT.getStatus());
        return message;
    }

    private ShareMsgReq req(String contactId, int contactType) {
        ShareMsgReq req = new ShareMsgReq();
        req.setMessageId(1L);
        req.setContactId(contactId);
        req.setContactType(contactType);
        return req;
    }

    // 转发目标类型与id前缀不一致直接拒绝
    @Test
    void shareMismatchedContactTypeRejected() {
        when(chatMessageMapper.selectByIdForUpdate(1L)).thenReturn(sentMessage());

        assertThatThrownBy(() -> service.share(req("U2", 1)))
                .isInstanceOf(AppException.class)
                .hasMessage("联系人类型无效");
        verify(chatMessageMapper, never()).insert(any(ChatMessage.class));
        verifyNoInteractions(chatSessionUserMapper);
    }

    private code.dream.zchat.entity.res.chat.ChatMessageRes recallableMessage() {
        code.dream.zchat.entity.res.chat.ChatMessageRes message = new code.dream.zchat.entity.res.chat.ChatMessageRes();
        message.setMessageId(1L);
        message.setSessionId("s1");
        message.setMessageType(MessageTypeEnum.TEXT.getType());
        message.setMessageContent("hi");
        message.setSendUserId("U1");
        message.setContactId("U2");
        message.setContactType(0);
        message.setSendUserNickname("u1");
        message.setSendTime(System.currentTimeMillis());
        message.setStatus(MessageStatusEnum.SENT.getStatus());
        return message;
    }

    private void mockRecallAccess(String sessionId) {
        UserContact contact = new UserContact();
        contact.setUserId("U1");
        contact.setContactId("U2");
        contact.setContactType(0);
        contact.setStatus(1);
        when(userContactMapper.findByUserIdAndContactId("U1", "U2")).thenReturn(contact);
        ChatSessionUser sessionUser = new ChatSessionUser();
        sessionUser.setSessionId(sessionId);
        lenient().when(chatSessionUserMapper.selectOne(any())).thenReturn(sessionUser);
    }

    // 撤回旧消息不能覆盖会话最新的 lastMessage
    @Test
    void recallOldMessageDoesNotOverwriteLastMessage() {
        when(chatMessageMapper.selectChatMessageById(1L, "U1")).thenReturn(recallableMessage());
        when(chatMessageMapper.countMsgAbove("s1", 1L)).thenReturn(2);
        mockRecallAccess("s1");

        service.recall(1L);

        verify(chatSessionMapper, never()).update(any());
    }

    // 撤回最新消息才更新会话 lastMessage
    @Test
    void recallLatestMessageUpdatesLastMessage() {
        when(chatMessageMapper.selectChatMessageById(1L, "U1")).thenReturn(recallableMessage());
        when(chatMessageMapper.countMsgAbove("s1", 1L)).thenReturn(0);
        mockRecallAccess("s1");

        service.recall(1L);

        verify(chatMessageMapper).selectByIdForUpdate(1L);
        org.mockito.ArgumentCaptor<com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<code.dream.zchat.entity.po.ChatSession>> captor =
                org.mockito.ArgumentCaptor.forClass(com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper.class);
        verify(chatSessionMapper).update(captor.capture());
        // 条件更新：只有会话当前最新消息时间不晚于被撤回消息时才覆盖摘要，避免和并发发送竞态
        assertThat(captor.getValue().getSqlSegment()).contains("last_receive_time <=");
    }

    // 撤回聊天记录快照时删除快照文件关系，避免孤儿文件永久无法清理
    @Test
    void recallChatRecordDeletesRecordFileLinks() {
        code.dream.zchat.entity.res.chat.ChatMessageRes record = recallableMessage();
        record.setMessageType(MessageTypeEnum.CHAT_RECORD.getType());
        when(chatMessageMapper.selectChatMessageById(1L, "U1")).thenReturn(record);
        when(chatMessageMapper.selectRecordFileIds(1L)).thenReturn(java.util.List.of(7));
        mockRecallAccess("s1");

        service.recall(1L);

        verify(chatMessageMapper).deleteRecordFileByMessageId(1L);
        verify(chatMessageMapper).deleteFavoriteFilesByMessageId(1L);
        verify(channelContextUtils).recallMessage(any());
    }

    // 退群后不能再撤回旧消息改动群历史和会话摘要
    @Test
    void recallAfterLeavingGroupRejected() {
        code.dream.zchat.entity.res.chat.ChatMessageRes message = recallableMessage();
        message.setContactId("G1");
        message.setContactType(1);
        when(chatMessageMapper.selectChatMessageById(1L, "U1")).thenReturn(message);
        UserContact group = new UserContact();
        group.setUserId("U1");
        group.setContactId("G1");
        group.setContactType(1);
        group.setStatus(2);
        when(userContactMapper.findByUserIdAndContactId("U1", "G1")).thenReturn(group);

        assertThatThrownBy(() -> service.recall(1L))
                .isInstanceOf(AppException.class)
                .hasMessage("您与对方还不是好友");
        verify(chatMessageMapper, never()).update(any(), any());
    }

    // 通话记录不能转发（接收方会误触发通话页）
    @Test
    void shareCallMessageRejected() {
        ChatMessage call = sentMessage();
        call.setMessageType(MessageTypeEnum.VIDEO_CALL.getType());
        when(chatMessageMapper.selectByIdForUpdate(1L)).thenReturn(call);

        assertThatThrownBy(() -> service.share(req("U2", 0)))
                .isInstanceOf(AppException.class)
                .hasMessage("该类型消息不能转发");
        verify(chatMessageMapper, never()).insert(any(ChatMessage.class));
    }

    // 群聊消息列表只查入群之后的消息（传 minSendTime=user_contact.create_time）
    @Test
    void groupMessageListStartsAtJoinTime() {
        UserContact group = new UserContact();
        group.setUserId("U1");
        group.setContactId("G1");
        group.setContactType(1);
        group.setStatus(1);
        group.setCreateTime(5000L);
        when(userContactMapper.findByUserIdAndContactId("U1", "G1")).thenReturn(group);
        ChatSessionUser sessionUser = new ChatSessionUser();
        sessionUser.setSessionId("g1");
        when(chatSessionUserMapper.selectOne(any())).thenReturn(sessionUser);
        when(chatMessageMapper.selectChatMessages(any(), eq("g1"), isNull(), eq("U1"), eq(5000L)))
                .thenReturn(new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>());
        GetMsgListReq req = new GetMsgListReq();
        req.setPage(1);
        req.setPageSize(20);
        req.setContactId("G1");

        service.getMsgList(req);

        verify(chatMessageMapper).selectChatMessages(any(), eq("g1"), isNull(), eq("U1"), eq(5000L));
    }

    // 入群前的消息不能通过页码接口定位
    @Test
    void oldGroupMessagePageNumRejected() {
        ChatMessage old = sentMessage();
        old.setSessionId("g1");
        old.setContactId("G1");
        old.setContactType(1);
        old.setSendTime(100L);
        when(chatMessageMapper.selectById(1L)).thenReturn(old);
        ChatSessionUser sessionUser = new ChatSessionUser();
        sessionUser.setSessionId("g1");
        when(chatSessionUserMapper.selectOne(any())).thenReturn(sessionUser);
        UserContact group = new UserContact();
        group.setUserId("U1");
        group.setContactId("G1");
        group.setContactType(1);
        group.setStatus(1);
        group.setCreateTime(5000L);
        when(userContactMapper.findByUserIdAndContactId("U1", "G1")).thenReturn(group);

        assertThatThrownBy(() -> service.getMsgPageNum(1L, 20))
                .isInstanceOf(AppException.class)
                .hasMessage("消息不存在");
        verify(chatMessageMapper, never()).countMsgAboveSince(anyString(), anyLong(), anyLong());
    }

    // 群聊入群前消息不能通过转发接口读取
    @Test
    void shareOldGroupMessageRejected() {
        ChatMessage old = sentMessage();
        old.setSessionId("g1");
        old.setContactId("G1");
        old.setContactType(1);
        old.setSendTime(100L);
        when(chatMessageMapper.selectByIdForUpdate(1L)).thenReturn(old);
        UserContact target = new UserContact();
        target.setUserId("U1");
        target.setContactId("U2");
        target.setContactType(0);
        target.setStatus(1);
        when(userContactMapper.findByUserIdAndContactId("U1", "U2")).thenReturn(target);
        ChatSessionUser sessionUser = new ChatSessionUser();
        sessionUser.setSessionId("g1");
        when(chatSessionUserMapper.selectOne(any())).thenReturn(sessionUser);
        UserContact sourceGroup = new UserContact();
        sourceGroup.setUserId("U1");
        sourceGroup.setContactId("G1");
        sourceGroup.setContactType(1);
        sourceGroup.setStatus(1);
        sourceGroup.setCreateTime(5000L);
        when(userContactMapper.findByUserIdAndContactId("U1", "G1")).thenReturn(sourceGroup);
        // 单聊转发会校验接收方一侧也是好友
        UserContact reverse = new UserContact();
        reverse.setUserId("U2");
        reverse.setContactId("U1");
        reverse.setContactType(0);
        reverse.setStatus(1);
        when(userContactMapper.findByUserIdAndContactId("U2", "U1")).thenReturn(reverse);

        ShareMsgReq req = req("U2", 0);
        assertThatThrownBy(() -> service.share(req))
                .isInstanceOf(AppException.class)
                .hasMessage("消息不存在");
        verify(chatMessageMapper, never()).insert(any(ChatMessage.class));
    }

    // 已清空/删除会话时，清空时间之前的消息不能通过转发接口读取
    @Test
    void shareClearedMessageRejected() {
        ChatMessage old = sentMessage();
        old.setContactId("U2");
        old.setContactType(0);
        old.setSendTime(500L);
        when(chatMessageMapper.selectByIdForUpdate(1L)).thenReturn(old);
        UserContact target = new UserContact();
        target.setUserId("U1");
        target.setContactId("U2");
        target.setContactType(0);
        target.setStatus(1);
        when(userContactMapper.findByUserIdAndContactId("U1", "U2")).thenReturn(target);
        UserContact reverse = new UserContact();
        reverse.setUserId("U2");
        reverse.setContactId("U1");
        reverse.setContactType(0);
        reverse.setStatus(1);
        when(userContactMapper.findByUserIdAndContactId("U2", "U1")).thenReturn(reverse);
        ChatSessionUser cleared = new ChatSessionUser();
        cleared.setSessionId("s0");
        cleared.setClearTime(1000L);
        when(chatSessionUserMapper.selectOne(any())).thenReturn(cleared);

        assertThatThrownBy(() -> service.share(req("U2", 0)))
                .isInstanceOf(AppException.class)
                .hasMessage("消息不存在");
        verify(chatMessageMapper, never()).insert(any(ChatMessage.class));
    }

    // 转发到已解散群被拒绝
    @Test
    void shareToDissolvedGroupRejected() {
        when(chatMessageMapper.selectByIdForUpdate(1L)).thenReturn(sentMessage());
        UserContact groupContact = new UserContact();
        groupContact.setUserId("U1");
        groupContact.setContactId("G1");
        groupContact.setContactType(1);
        groupContact.setStatus(1);
        when(userContactMapper.findByUserIdAndContactId("U1", "G1")).thenReturn(groupContact);
        Group group = new Group();
        group.setGroupId("G1");
        group.setStatus(GroupStatusEnum.DISSOLVE.getStatus());
        when(groupMapper.selectById("G1")).thenReturn(group);

        assertThatThrownBy(() -> service.share(req("G1", 1)))
                .isInstanceOf(AppException.class)
                .hasMessage("群聊状态异常");
        verify(chatMessageMapper, never()).insert(any(ChatMessage.class));
    }

    // 事务内转发到群先锁定目标群行，避免与解散并发
    @Test
    void shareToGroupLocksGroupRowInActiveTransaction() {
        when(chatMessageMapper.selectByIdForUpdate(1L)).thenReturn(sentMessage());
        UserContact targetContact = new UserContact();
        targetContact.setUserId("U1");
        targetContact.setContactId("G1");
        targetContact.setContactType(1);
        targetContact.setStatus(1);
        when(userContactMapper.findByUserIdAndContactId("U1", "G1")).thenReturn(targetContact);
        Group group = new Group();
        group.setGroupId("G1");
        group.setGroupName("测试群");
        group.setStatus(GroupStatusEnum.NORMAL.getStatus());
        when(groupMapper.selectByIdForUpdate("G1")).thenReturn(group);
        ChatSessionUser sessionUser = new ChatSessionUser();
        sessionUser.setSessionId("g1");
        when(chatSessionUserMapper.selectOne(any())).thenReturn(sessionUser);
        org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            service.share(req("G1", 1));

            verify(groupMapper).selectByIdForUpdate("G1");
            verify(groupMapper, never()).selectById("G1");
        } finally {
            org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }

    private void mockShareToGroup(String groupNickname) {
        when(chatMessageMapper.selectByIdForUpdate(1L)).thenReturn(sentMessage());
        UserContact targetContact = new UserContact();
        targetContact.setUserId("U1");
        targetContact.setContactId("G1");
        targetContact.setContactType(1);
        targetContact.setStatus(1);
        targetContact.setGroupNickname(groupNickname);
        when(userContactMapper.findByUserIdAndContactId("U1", "G1")).thenReturn(targetContact);
        Group group = new Group();
        group.setGroupId("G1");
        group.setGroupName("测试群");
        group.setStatus(GroupStatusEnum.NORMAL.getStatus());
        when(groupMapper.selectById("G1")).thenReturn(group);
        ChatSessionUser sessionUser = new ChatSessionUser();
        sessionUser.setSessionId("g1");
        when(chatSessionUserMapper.selectOne(any())).thenReturn(sessionUser);
    }

    // 转发到群：发送方名称优先用目标群里的群昵称，并写进会话 lastMessage 前缀
    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void shareToGroupUsesGroupNickname() {
        mockShareToGroup("老张");

        code.dream.zchat.entity.res.chat.ChatMessageRes res = service.share(req("G1", 1));

        assertThat(res.getSendUserNickname()).isEqualTo("老张");
        org.mockito.ArgumentCaptor<com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper> captor =
                org.mockito.ArgumentCaptor.forClass(
                        com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper.class);
        verify(chatSessionMapper).update(captor.capture());
        assertThat(captor.getValue().getParamNameValuePairs().values()).contains("老张: hi");
    }

    // 转发到群：没有群昵称时回退账号昵称
    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void shareToGroupFallsBackToNickname() {
        mockShareToGroup(null);

        code.dream.zchat.entity.res.chat.ChatMessageRes res = service.share(req("G1", 1));

        assertThat(res.getSendUserNickname()).isEqualTo("u1");
        org.mockito.ArgumentCaptor<com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper> captor =
                org.mockito.ArgumentCaptor.forClass(
                        com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper.class);
        verify(chatSessionMapper).update(captor.capture());
        assertThat(captor.getValue().getParamNameValuePairs().values()).contains("u1: hi");
    }

    // 转发是独立消息，不能把原消息的客户端幂等ID带进新行（否则撞唯一索引）
    @Test
    void shareClearsSourceClientMsgId() {
        UserContact targetContact = new UserContact();
        targetContact.setUserId("U1");
        targetContact.setContactId("G1");
        targetContact.setContactType(1);
        targetContact.setStatus(1);
        when(userContactMapper.findByUserIdAndContactId("U1", "G1")).thenReturn(targetContact);
        Group group = new Group();
        group.setGroupId("G1");
        group.setGroupName("测试群");
        group.setStatus(GroupStatusEnum.NORMAL.getStatus());
        when(groupMapper.selectById("G1")).thenReturn(group);
        ChatSessionUser sourceSession = new ChatSessionUser();
        sourceSession.setSessionId("s0");
        ChatSessionUser targetSession = new ChatSessionUser();
        targetSession.setSessionId("g1");
        when(chatSessionUserMapper.selectOne(any())).thenReturn(sourceSession, targetSession);
        ChatMessage source = sentMessage();
        source.setClientMsgId("x");
        when(chatMessageMapper.selectByIdForUpdate(1L)).thenReturn(source);
        when(chatMessageMapper.insert(any(ChatMessage.class))).thenAnswer(invocation -> {
            ChatMessage inserted = invocation.getArgument(0);
            inserted.setMessageId(99L);
            return 1;
        });

        service.share(req("G1", 1));

        verify(chatMessageMapper).selectByIdForUpdate(1L);
        org.mockito.ArgumentCaptor<ChatMessage> captor =
                org.mockito.ArgumentCaptor.forClass(ChatMessage.class);
        verify(chatMessageMapper).insert(captor.capture());
        assertThat(captor.getValue().getClientMsgId()).isNull();
        assertThat(captor.getValue().getMessageId()).isEqualTo(99L);
    }

    // 单聊转发也要校验接收方一侧仍是好友，单删/状态不一致时不能转发
    @Test
    void shareAfterSingleSideDeleteRejected() {
        when(chatMessageMapper.selectByIdForUpdate(1L)).thenReturn(sentMessage());
        UserContact target = new UserContact();
        target.setUserId("U1");
        target.setContactId("U2");
        target.setContactType(0);
        target.setStatus(1);
        when(userContactMapper.findByUserIdAndContactId("U1", "U2")).thenReturn(target);
        UserContact reverse = new UserContact();
        reverse.setUserId("U2");
        reverse.setContactId("U1");
        reverse.setContactType(0);
        reverse.setStatus(3);
        when(userContactMapper.findByUserIdAndContactId("U2", "U1")).thenReturn(reverse);

        assertThatThrownBy(() -> service.share(req("U2", 0)))
                .isInstanceOf(AppException.class)
                .hasMessage("您与对方不是好友关系");
        verify(chatMessageMapper, never()).insert(any(ChatMessage.class));
    }

    // 转发文本给机器人同样要触发 AI 回复
    @Test
    void shareToRobotTriggersAiReply() {
        ChatMessage source = sentMessage();
        source.setContactId("U9");
        source.setContactType(0);
        when(chatMessageMapper.selectByIdForUpdate(1L)).thenReturn(source);
        UserContact target = new UserContact();
        target.setUserId("U1");
        target.setContactId("URobot");
        target.setContactType(0);
        target.setStatus(1);
        UserContact reverse = new UserContact();
        reverse.setUserId("URobot");
        reverse.setContactId("U1");
        reverse.setContactType(0);
        reverse.setStatus(1);
        when(userContactMapper.findByUserIdAndContactId("U1", "URobot")).thenReturn(target);
        when(userContactMapper.findByUserIdAndContactId("URobot", "U1")).thenReturn(reverse);
        ChatSessionUser sourceSession = new ChatSessionUser();
        sourceSession.setSessionId("s0");
        ChatSessionUser targetSession = new ChatSessionUser();
        targetSession.setSessionId("robotSession");
        when(chatSessionUserMapper.selectOne(any())).thenReturn(sourceSession, targetSession);
        IAiRobotService aiRobotService = mock(IAiRobotService.class);
        when(aiRobotServiceProvider.getIfAvailable()).thenReturn(aiRobotService);
        when(chatMessageMapper.insert(any(ChatMessage.class))).thenAnswer(invocation -> {
            ChatMessage inserted = invocation.getArgument(0);
            inserted.setMessageId(99L);
            return 1;
        });

        code.dream.zchat.entity.res.chat.ChatMessageRes res = service.share(req("URobot", 0));

        assertThat(res.getMessageId()).isEqualTo(99L);
        verify(aiRobotService).triggerReply(eq("robotSession"), eq("U1"), eq(MessageTypeEnum.TEXT.getType()),
                isNull(), eq("hi"), isNull(), isNull());
        verify(channelContextUtils).sendChatMessage(any(code.dream.zchat.entity.res.chat.ChatMessageRes.class));
    }

    // 名片/聊天记录转发给机器人也要触发“不支持类型”提示
    @Test
    void shareUnsupportedTypesToRobotStillTriggerNotice() {
        UserContact target = new UserContact();
        target.setUserId("U1");
        target.setContactId("URobot");
        target.setContactType(0);
        target.setStatus(1);
        UserContact reverse = new UserContact();
        reverse.setUserId("URobot");
        reverse.setContactId("U1");
        reverse.setContactType(0);
        reverse.setStatus(1);
        when(userContactMapper.findByUserIdAndContactId("U1", "URobot")).thenReturn(target);
        when(userContactMapper.findByUserIdAndContactId("URobot", "U1")).thenReturn(reverse);
        ChatSessionUser sourceSession = new ChatSessionUser();
        sourceSession.setSessionId("s0");
        ChatSessionUser targetSession = new ChatSessionUser();
        targetSession.setSessionId("robotSession");
        IAiRobotService aiRobotService = mock(IAiRobotService.class);
        when(aiRobotServiceProvider.getIfAvailable()).thenReturn(aiRobotService);
        when(chatMessageMapper.insert(any(ChatMessage.class))).thenAnswer(invocation -> {
            ChatMessage inserted = invocation.getArgument(0);
            inserted.setMessageId(99L);
            return 1;
        });

        for (MessageTypeEnum type : List.of(MessageTypeEnum.PERSONAL_CARD, MessageTypeEnum.CHAT_RECORD)) {
            ChatMessage source = sentMessage();
            source.setMessageType(type.getType());
            source.setContactId("U9");
            source.setContactType(0);
            when(chatMessageMapper.selectByIdForUpdate(1L)).thenReturn(source);
            when(chatSessionUserMapper.selectOne(any())).thenReturn(sourceSession, targetSession);

            service.share(req("URobot", 0));

            verify(aiRobotService).triggerReply(eq("robotSession"), eq("U1"), eq(type.getType()),
                    isNull(), eq("hi"), isNull(), isNull());
        }
    }

    // 搜索定位页码边界：pageSize=15 时，目标消息上方 0/15/30 条分别落在第 1/2/3 页
    @Test
    void msgPageNumBoundaries() {
        ChatMessage message = new ChatMessage();
        message.setMessageId(100L);
        message.setSessionId("s1");
        message.setContactType(0);
        message.setSendTime(2000L);
        ChatSessionUser sessionUser = new ChatSessionUser();
        sessionUser.setSessionId("s1");
        sessionUser.setClearTime(0L);
        when(chatMessageMapper.selectById(100L)).thenReturn(message);
        when(chatSessionUserMapper.selectOne(any())).thenReturn(sessionUser);
        when(chatMessageMapper.countMsgAboveSince("s1", 100L, null)).thenReturn(0, 15, 30);

        assertThat(service.getMsgPageNum(100L, 15)).isEqualTo(1);
        assertThat(service.getMsgPageNum(100L, 15)).isEqualTo(2);
        assertThat(service.getMsgPageNum(100L, 15)).isEqualTo(3);
        verify(chatMessageMapper, times(3)).countMsgAboveSince("s1", 100L, null);
    }

    @Test
    void blockedFriendHistoryStillReadable() {
        UserContact blocked = new UserContact();
        blocked.setUserId("U1");
        blocked.setContactId("U2");
        blocked.setContactType(0);
        blocked.setStatus(5);
        when(userContactMapper.findByUserIdAndContactId("U1", "U2")).thenReturn(blocked);
        ChatSessionUser sessionUser = new ChatSessionUser();
        sessionUser.setSessionId("s1");
        when(chatSessionUserMapper.selectOne(any())).thenReturn(sessionUser);
        when(chatMessageMapper.selectChatMessages(any(), eq("s1"), isNull(), eq("U1"), isNull()))
                .thenReturn(new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>());
        GetMsgListReq req = new GetMsgListReq();
        req.setPage(1);
        req.setPageSize(20);
        req.setContactId("U2");

        service.getMsgList(req);

        verify(chatMessageMapper).selectChatMessages(any(), eq("s1"), isNull(), eq("U1"), isNull());
    }

    @Test
    void blockedFriendCannotForwardToBlocker() {
        when(chatMessageMapper.selectByIdForUpdate(1L)).thenReturn(sentMessage());
        UserContact target = new UserContact();
        target.setUserId("U1");
        target.setContactId("U2");
        target.setContactType(0);
        target.setStatus(5);
        when(userContactMapper.findByUserIdAndContactId("U1", "U2")).thenReturn(target);
        UserContact reverse = new UserContact();
        reverse.setUserId("U2");
        reverse.setContactId("U1");
        reverse.setContactType(0);
        reverse.setStatus(4);
        when(userContactMapper.findByUserIdAndContactId("U2", "U1")).thenReturn(reverse);

        assertThatThrownBy(() -> service.share(req("U2", 0)))
                .isInstanceOf(AppException.class)
                .hasMessage("消息已发出，但被对方拒收了");
        verify(chatMessageMapper, never()).insert(any(ChatMessage.class));
    }

    @Test
    void blockerCanForwardToBlockedFriend() {
        when(chatMessageMapper.selectByIdForUpdate(1L)).thenReturn(sentMessage());
        UserContact target = new UserContact();
        target.setUserId("U1");
        target.setContactId("U2");
        target.setContactType(0);
        target.setStatus(4);
        when(userContactMapper.findByUserIdAndContactId("U1", "U2")).thenReturn(target);
        UserContact reverse = new UserContact();
        reverse.setUserId("U2");
        reverse.setContactId("U1");
        reverse.setContactType(0);
        reverse.setStatus(5);
        when(userContactMapper.findByUserIdAndContactId("U2", "U1")).thenReturn(reverse);
        ChatSessionUser sourceSession = new ChatSessionUser();
        sourceSession.setSessionId("s0");
        ChatSessionUser targetSession = new ChatSessionUser();
        targetSession.setSessionId("s1");
        when(chatSessionUserMapper.selectOne(any())).thenReturn(sourceSession, targetSession);
        when(chatMessageMapper.insert(any(ChatMessage.class))).thenAnswer(invocation -> {
            ChatMessage inserted = invocation.getArgument(0);
            inserted.setMessageId(99L);
            return 1;
        });

        service.share(req("U2", 0));

        verify(chatMessageMapper).insert(any(ChatMessage.class));
    }

    // 转发只带消息本体：剥离引用快照与 @ 字段，保留 duration 等其它 data 键
    @Test
    void shareStripsReplyAndMentionDataPreservingOthers() {
        UserContact target = new UserContact();
        target.setUserId("U1");
        target.setContactId("U2");
        target.setContactType(0);
        target.setStatus(1);
        when(userContactMapper.findByUserIdAndContactId("U1", "U2")).thenReturn(target);
        UserContact reverse = new UserContact();
        reverse.setUserId("U2");
        reverse.setContactId("U1");
        reverse.setContactType(0);
        reverse.setStatus(1);
        when(userContactMapper.findByUserIdAndContactId("U2", "U1")).thenReturn(reverse);
        ChatSessionUser sourceSession = new ChatSessionUser();
        sourceSession.setSessionId("s0");
        ChatSessionUser targetSession = new ChatSessionUser();
        targetSession.setSessionId("s1");
        when(chatSessionUserMapper.selectOne(any())).thenReturn(sourceSession, targetSession);
        ChatMessage source = sentMessage();
        source.setData("{\"reply\":{\"messageId\":55},\"atUserIds\":[\"U2\"],"
                + "\"atNames\":{\"U2\":\"张三\"},\"atAll\":true,\"duration\":5}");
        when(chatMessageMapper.selectByIdForUpdate(1L)).thenReturn(source);
        when(chatMessageMapper.insert(any(ChatMessage.class))).thenAnswer(invocation -> {
            ChatMessage inserted = invocation.getArgument(0);
            inserted.setMessageId(99L);
            return 1;
        });

        service.share(req("U2", 0));

        org.mockito.ArgumentCaptor<ChatMessage> captor =
                org.mockito.ArgumentCaptor.forClass(ChatMessage.class);
        verify(chatMessageMapper).insert(captor.capture());
        cn.hutool.json.JSONObject data = cn.hutool.json.JSONUtil.parseObj(captor.getValue().getData());
        assertThat(data.containsKey("reply")).isFalse();
        assertThat(data.containsKey("atUserIds")).isFalse();
        assertThat(data.containsKey("atNames")).isFalse();
        assertThat(data.containsKey("atAll")).isFalse();
        assertThat(data.getInt("duration")).isEqualTo(5);
    }
}
