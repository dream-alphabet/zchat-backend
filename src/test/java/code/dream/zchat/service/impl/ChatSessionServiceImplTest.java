package code.dream.zchat.service.impl;

import code.dream.zchat.collector.ChatMessageMetricsCollector;
import code.dream.zchat.entity.po.ChatFile;
import code.dream.zchat.entity.enums.FileTypeEnum;
import code.dream.zchat.entity.enums.GroupStatusEnum;
import code.dream.zchat.entity.enums.MessageStatusEnum;
import code.dream.zchat.entity.po.ChatMessage;
import code.dream.zchat.entity.po.ChatSessionUser;
import code.dream.zchat.entity.po.Group;
import code.dream.zchat.entity.po.User;
import code.dream.zchat.entity.po.UserContact;
import code.dream.zchat.entity.req.chat.SendMsgReq;
import code.dream.zchat.entity.req.chat.UnreadSyncReq;
import code.dream.zchat.entity.res.chat.ChatMessageRes;
import code.dream.zchat.entity.enums.MessageTypeEnum;
import code.dream.zchat.exception.AppException;
import code.dream.zchat.mapper.*;
import code.dream.zchat.service.ChatFileService;
import code.dream.zchat.service.ai.IAiRobotService;
import code.dream.zchat.utils.RedisUtils;
import code.dream.zchat.utils.StringTools;
import code.dream.zchat.utils.UserContextUtils;
import code.dream.zchat.websocket.utils.ChannelContextUtils;
import code.dream.zchat.websocket.entity.UnreadCountDO;
import code.dream.zchat.websocket.entity.UnreadCursorDO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.Map;

@ExtendWith(MockitoExtension.class)
class ChatSessionServiceImplTest {

    @Mock
    ChatSessionUserMapper chatSessionUserMapper;
    @Mock
    UserContactMapper userContactMapper;
    @Mock
    ChatMessageMapper chatMessageMapper;
    @Mock
    ChatFileService chatFileService;
    @Mock
    ChannelContextUtils channelContextUtils;
    @Mock
    UserMapper userMapper;
    @Mock
    GroupMapper groupMapper;
    @Mock
    ChatSessionMapper chatSessionMapper;
    @Mock
    UserContactApplyMapper userContactApplyMapper;
    @Mock
    ChatMessageMetricsCollector chatMessageMetricsCollector;
    @Mock
    RedisUtils redisUtils;
    @Mock
    ObjectProvider<IAiRobotService> aiRobotServiceProvider;
    @Mock
    TransactionTemplate transactionTemplate;

    ChatSessionServiceImpl service;

    @BeforeEach
    void setUp() {
        // 初始化 MyBatis-Plus lambda 元数据缓存，纯单测环境没有 MyBatis 容器（ChatSession 用于更新会话摘要）
        org.apache.ibatis.builder.MapperBuilderAssistant assistant =
                new org.apache.ibatis.builder.MapperBuilderAssistant(
                        new com.baomidou.mybatisplus.core.MybatisConfiguration(), "");
        com.baomidou.mybatisplus.core.metadata.TableInfoHelper.initTableInfo(assistant,
                code.dream.zchat.entity.po.ChatSession.class);
        lenient().when(transactionTemplate.execute(any())).thenAnswer(invocation -> {
            TransactionCallback<?> callback = invocation.getArgument(0);
            return callback.doInTransaction(mock(TransactionStatus.class));
        });
        lenient().when(redisUtils.tryAddQuota(anyString(), anyString(), anyLong(), anyLong(), anyLong())).thenReturn(true);
        service = new ChatSessionServiceImpl(chatSessionUserMapper, userContactMapper, chatMessageMapper,
                chatFileService, channelContextUtils, userMapper, groupMapper,
                chatSessionMapper, userContactApplyMapper, chatMessageMetricsCollector, redisUtils, aiRobotServiceProvider,
                transactionTemplate);
    }

    private SendMsgReq rtcReq(String contactId, int contactType, String content) {
        SendMsgReq req = new SendMsgReq();
        req.setContactId(contactId);
        req.setContactType(contactType);
        req.setMessageType(MessageTypeEnum.RTC_SIGNAL.getType());
        req.setMessageContent(content);
        return req;
    }

    @Test
    void syncUnreadUsesClientCursorsAndReturnsApplyCursor() {
        User user = new User();
        user.setUserId("U1");
        user.setLastOffTime(1000L);
        UserContextUtils.setUser(user);
        try {
            when(userMapper.selectById("U1")).thenReturn(user);
            UnreadCountDO chat = new UnreadCountDO();
            chat.setSessionId("s1");
            chat.setUnreadCount(2);
            chat.setLastMessageId(99L);
            when(chatMessageMapper.getUnreadCountWithCursors(eq("U1"), eq(1000L), anyList()))
                    .thenReturn(List.of(chat));
            UnreadCountDO apply = new UnreadCountDO();
            apply.setUnreadCount(1);
            apply.setLastMessageId(55L);
            when(userContactApplyMapper.getUnreadCountWithCursor("U1", 1000L, 40L)).thenReturn(apply);
            UnreadSyncReq req = new UnreadSyncReq();
            req.setCursors(Map.of("s1", 50L));
            req.setLastApplyId(40L);

            List<UnreadCountDO> result = service.syncUnread(req);

            assertThat(result).extracting(UnreadCountDO::getSessionId)
                    .containsExactly("s1", code.dream.zchat.websocket.entity.UnreadTypeEnum.CONTACT_APPLY.getType());
            ArgumentCaptor<List<UnreadCursorDO>> captor = ArgumentCaptor.forClass(List.class);
            verify(chatMessageMapper).getUnreadCountWithCursors(eq("U1"), eq(1000L), captor.capture());
            assertThat(captor.getValue()).containsExactly(new UnreadCursorDO("s1", 50L));
        } finally {
            UserContextUtils.removeUser();
        }
    }

    private String userSessionId(String a, String b) {
        return StringTools.getChatSessionId(new String[]{a, b});
    }

    private String rtcLockJson(String sessionId, String contactId) {
        return "{\"sessionId\":\"" + sessionId + "\",\"contactId\":\"" + contactId + "\"}";
    }

    private String rtcLockJson(String sessionId, String contactId, Long callMessageId) {
        return "{\"sessionId\":\"" + sessionId + "\",\"contactId\":\"" + contactId
                + "\",\"callMessageId\":" + callMessageId + "}";
    }

    private void mockFriendAndSession(String senderId, String contactId) {
        UserContact contact = new UserContact();
        contact.setUserId(senderId);
        contact.setContactId(contactId);
        contact.setContactType(0);
        contact.setStatus(1);
        // RTC 信令跳过好友/会话查询，使用 lenient 避免未用 stub 报错
        lenient().when(userContactMapper.findByUserIdAndContactId(senderId, contactId)).thenReturn(contact);
        // 单聊发送时还会校验接收方一侧的反向好友关系
        lenient().when(userContactMapper.findByUserIdAndContactId(contactId, senderId)).thenReturn(contact);
        ChatSessionUser sessionUser = new ChatSessionUser();
        sessionUser.setSessionId(userSessionId(senderId, contactId));
        lenient().when(chatSessionUserMapper.selectOne(any())).thenReturn(sessionUser);
        User sender = new User();
        sender.setUserId(senderId);
        sender.setNickname("sender");
        lenient().when(userMapper.selectById(senderId)).thenReturn(sender);
    }

    // contactType 与 contactId 前缀不一致直接拒绝
    @Test
    void mismatchedContactTypeRejected() {
        SendMsgReq req = new SendMsgReq();
        req.setContactId("U2");
        req.setContactType(1);
        req.setMessageType(MessageTypeEnum.TEXT.getType());
        req.setMessageContent("hi");

        assertThatThrownBy(() -> service.sendMessage(req, "U1"))
                .isInstanceOf(AppException.class)
                .hasMessage("联系人类型无效");
        verifyNoInteractions(userContactMapper, chatSessionUserMapper, chatMessageMapper);
    }

    // 通话中删好友后：旧锁还在，被删除方发信令必须被拒绝
    @Test
    void rtcSignalAfterFriendDeletedRejected() {
        mockFriendAndSession("U1", "U2");
        UserContact deleted = new UserContact();
        deleted.setUserId("U1");
        deleted.setContactId("U2");
        deleted.setContactType(0);
        deleted.setStatus(2);
        when(userContactMapper.findByUserIdAndContactId("U1", "U2")).thenReturn(deleted);

        assertThatThrownBy(() -> service.sendMessage(
                rtcReq("U2", 0, "{\"type\":\"callEnd\",\"data\":{}}"), "U1"))
                .isInstanceOf(AppException.class)
                .hasMessage("您与对方不是好友关系");
        verify(redisUtils, never()).rtcUnlockIfEquals(anyString(), anyString());
        verify(redisUtils, never()).removeRtcStartTimeIfLockMatches(anyString(), anyString(), anyString(), any());
        verify(channelContextUtils, never()).sendChatMessage(any());
    }

    // 文本消息夹带文件必须在落盘/扣配额前拒绝
    @Test
    void fileOnTextMessageRejected() {
        SendMsgReq req = new SendMsgReq();
        req.setContactId("U2");
        req.setContactType(0);
        req.setMessageType(MessageTypeEnum.TEXT.getType());
        req.setMessageContent("hi");
        req.setFile(new MockMultipartFile("file", "x.bin", "application/octet-stream", new byte[]{1, 2}));

        assertThatThrownBy(() -> service.sendMessage(req, "U1"))
                .isInstanceOf(AppException.class)
                .hasMessage("消息类型无效");
        verify(chatFileService, never()).prepare(any(), any(), anyString());
    }

    @Test
    void emptyFileMessageRejectedBeforePrepare() {
        mockFriendAndSession("U1", "U2");
        SendMsgReq req = new SendMsgReq();
        req.setContactId("U2");
        req.setContactType(0);
        req.setMessageType(MessageTypeEnum.FILE.getType());
        req.setMessageContent("[文件]");
        req.setFile(new MockMultipartFile("file", "a.txt", "text/plain", new byte[0]));

        assertThatThrownBy(() -> service.sendMessage(req, "U1"))
                .isInstanceOf(AppException.class)
                .hasMessage("文件为空");
        verify(chatFileService, never()).prepare(any(), any(), anyString());
        verify(chatMessageMapper, never()).insert(any(ChatMessage.class));
    }

    @Test
    void emptyVoiceMessageRejectedBeforePrepare() {
        mockFriendAndSession("U1", "U2");
        SendMsgReq req = new SendMsgReq();
        req.setContactId("U2");
        req.setContactType(0);
        req.setMessageType(MessageTypeEnum.VOICE.getType());
        req.setMessageContent("[语音]");
        req.setFile(new MockMultipartFile("file", "a.m4a", "audio/mp4", new byte[0]));

        assertThatThrownBy(() -> service.sendMessage(req, "U1"))
                .isInstanceOf(AppException.class)
                .hasMessage("文件为空");
        verify(chatFileService, never()).prepare(any(), any(), anyString());
        verify(chatMessageMapper, never()).insert(any(ChatMessage.class));
    }

    // 拨号成功时用 tryRtcLockReturningValue 拿到的锁值做后续回滚/挂断，不再重新 getRtcLock
    @Test
    void callMessageLocksReturnWrittenValue() {
        UserContact contact = new UserContact();
        contact.setUserId("U1");
        contact.setContactId("U2");
        contact.setContactType(0);
        contact.setStatus(1);
        when(userContactMapper.findByUserIdAndContactId("U1", "U2")).thenReturn(contact);
        when(userContactMapper.findByUserIdAndContactId("U2", "U1")).thenReturn(contact);
        ChatSessionUser sessionUser = new ChatSessionUser();
        sessionUser.setSessionId("s1");
        when(chatSessionUserMapper.selectOne(any())).thenReturn(sessionUser);
        when(redisUtils.getHeartbeat("U2")).thenReturn("1");
        when(chatMessageMapper.insert(any(ChatMessage.class))).thenAnswer(inv -> {
            ((ChatMessage) inv.getArgument(0)).setMessageId(50L);
            return 1;
        });
        when(redisUtils.tryRtcLockReturningValue("U1", "s1", "U2", 50L)).thenReturn("lockU1");
        when(redisUtils.tryRtcLockReturningValue("U2", "s1", "U1", 50L)).thenReturn("lockU2");

        SendMsgReq req = new SendMsgReq();
        req.setContactId("U2");
        req.setContactType(0);
        req.setMessageType(MessageTypeEnum.VIDEO_CALL.getType());
        req.setMessageContent("视频通话");
        service.sendMessage(req, "U1");

        verify(redisUtils).tryRtcLockReturningValue("U1", "s1", "U2", 50L);
        verify(redisUtils).tryRtcLockReturningValue("U2", "s1", "U1", 50L);
    }

    // 发送方没有与当前联系人的成对通话锁时，伪造挂断信令直接拒绝且不推送
    @Test
    void forgedCallEndCannotUnlockOthers() {
        mockFriendAndSession("U1", "U2");
        // U1 实际在与 U3 通话，而不是 U2
        when(redisUtils.getRtcLock("U1")).thenReturn("{\"sessionId\":\"sOther\",\"contactId\":\"U3\"}");

        assertThatThrownBy(() -> service.sendMessage(rtcReq("U2", 0, "{\"type\":\"callEnd\",\"data\":{}}"), "U1"))
                .isInstanceOf(AppException.class)
                .hasMessage("通话不存在");

        verify(redisUtils, never()).rtcUnlockIfEquals(anyString(), anyString());
        verify(redisUtils, never()).removeRtcStartTimeIfLockMatches(anyString(), anyString(), anyString(), any());
        verify(chatMessageMapper, never()).updateMessageDataInSession(anyLong(), anyString(), anyString());
        verify(channelContextUtils, never()).sendChatMessage(any());
    }

    // 真正的通话方挂断：释放双方锁并记录通话状态
    @Test
    void validCallEndUnlocksBothAndRecordsCall() {
        mockFriendAndSession("U1", "U2");
        String sid = userSessionId("U1", "U2");
        String lockU1 = rtcLockJson(sid, "U2");
        String lockU2 = rtcLockJson(sid, "U1");
        when(redisUtils.getRtcLock("U1")).thenReturn(lockU1);
        when(redisUtils.getRtcLock("U2")).thenReturn(lockU2);
        when(redisUtils.removeRtcStartTimeIfLockMatches(anyString(), anyString(), eq(sid), any()))
                .thenReturn("{\"messageId\":99,\"startTime\":1000}");
        mockCallMessage(99L, sid, "U1", "U2");

        service.sendMessage(rtcReq("U2", 0, "{\"type\":\"callEnd\",\"data\":{\"messageId\":99}}"), "U1");

        verify(redisUtils).rtcUnlockIfEquals("U1", lockU1);
        verify(redisUtils).rtcUnlockIfEquals("U2", lockU2);
        org.mockito.InOrder order = inOrder(redisUtils);
        order.verify(redisUtils).removeRtcStartTimeIfLockMatches("U1", lockU1, sid, null);
        order.verify(redisUtils).rtcUnlockIfEquals("U1", lockU1);
        order.verify(redisUtils).rtcUnlockIfEquals("U2", lockU2);
        verify(chatMessageMapper).updateMessageDataInSession(eq(99L), eq(sid), anyString());
        verify(channelContextUtils).sendChatMessageToUser(any(), eq("U1"));
        verify(channelContextUtils).sendChatMessage(any());
    }

    // 拉黑时若双方正在通话，立即释放锁并把“已拉黑”结束信令推给双方
    @Test
    void blockEndsCurrentCallAndNotifiesBothSides() {
        String sid = userSessionId("U1", "U2");
        String lockU1 = rtcLockJson(sid, "U2", 99L);
        String lockU2 = rtcLockJson(sid, "U1", 99L);
        when(redisUtils.getRtcLock("U1")).thenReturn(lockU1);
        when(redisUtils.getRtcLock("U2")).thenReturn(lockU2);
        when(redisUtils.removeRtcStartTimeIfLockMatches("U1", lockU1, sid, 99L))
                .thenReturn("{\"messageId\":99,\"startTime\":1000}");
        mockCallMessage(99L, sid, "U1", "U2");

        service.endActiveCallOnBlock("U1", "U2");

        verify(redisUtils).removeRtcStartTimeIfLockMatches("U1", lockU1, sid, 99L);
        verify(redisUtils).rtcUnlockIfEquals("U1", lockU1);
        verify(redisUtils).rtcUnlockIfEquals("U2", lockU2);
        ArgumentCaptor<String> callData = ArgumentCaptor.forClass(String.class);
        verify(chatMessageMapper).updateMessageDataInSession(eq(99L), eq(sid), callData.capture());
        assertThat(callData.getValue()).contains("\"status\":3").contains("\"duration\"");
        ArgumentCaptor<ChatMessageRes> signals = ArgumentCaptor.forClass(ChatMessageRes.class);
        ArgumentCaptor<String> receivers = ArgumentCaptor.forClass(String.class);
        verify(channelContextUtils, times(2)).sendChatMessageToUser(signals.capture(), receivers.capture());
        assertThat(receivers.getAllValues()).containsExactly("U1", "U2");
        assertThat(signals.getAllValues()).extracting(ChatMessageRes::getSendUserId)
                .containsExactly("U2", "U1");
        for (ChatMessageRes signal : signals.getAllValues()) {
            assertThat(signal.getSessionId()).isEqualTo(sid);
            assertThat(signal.getMessageType()).isEqualTo(MessageTypeEnum.RTC_SIGNAL.getType());
            assertThat(signal.getStatus()).isEqualTo(MessageStatusEnum.SENT.getStatus());
            assertThat(signal.getMessageContent()).contains("\"reason\":\"blocked\"");
            assertThat(signal.getData()).contains("\"status\":3");
        }
    }

    // 不存在成对通话锁时拉黑不碰双方的其它通话
    @Test
    void blockWithoutCurrentCallDoesNotTouchLocks() {
        service.endActiveCallOnBlock("U1", "U2");

        verify(redisUtils, never()).rtcUnlockIfEquals(anyString(), anyString());
        verify(channelContextUtils, never()).sendChatMessageToUser(any(), anyString());
    }

    // 同一对好友上一通电话迟到的 callEnd 不能释放新通话的锁和开始时间
    @Test
    void staleCallEndCannotUnlockNewCall() {
        mockFriendAndSession("U1", "U2");
        String sid = userSessionId("U1", "U2");
        String lockU1 = rtcLockJson(sid, "U2", 100L);
        String lockU2 = rtcLockJson(sid, "U1", 100L);
        when(redisUtils.getRtcLock("U1")).thenReturn(lockU1);
        when(redisUtils.getRtcLock("U2")).thenReturn(lockU2);

        assertThatThrownBy(() -> service.sendMessage(
                rtcReq("U2", 0, "{\"type\":\"callEnd\",\"data\":{\"messageId\":99}}"), "U1"))
                .isInstanceOf(AppException.class)
                .hasMessage("通话不存在");

        verify(redisUtils, never()).rtcUnlockIfEquals(anyString(), anyString());
        verify(redisUtils, never()).removeRtcStartTimeIfLockMatches(anyString(), anyString(), anyString(), any());
        verify(chatMessageMapper, never()).updateMessageDataInSession(anyLong(), anyString(), anyString());
        verify(channelContextUtils, never()).sendChatMessage(any());
    }

    // 新锁带有本次通话消息 id 时，匹配的 callEnd 正常解锁
    @Test
    void currentCallEndUnlocksNewCall() {
        mockFriendAndSession("U1", "U2");
        String sid = userSessionId("U1", "U2");
        String lockU1 = rtcLockJson(sid, "U2", 99L);
        String lockU2 = rtcLockJson(sid, "U1", 99L);
        when(redisUtils.getRtcLock("U1")).thenReturn(lockU1);
        when(redisUtils.getRtcLock("U2")).thenReturn(lockU2);
        when(redisUtils.removeRtcStartTimeIfLockMatches(anyString(), anyString(), eq(sid), any())).thenReturn(null);
        mockCallMessage(99L, sid, "U1", "U2");

        service.sendMessage(rtcReq("U2", 0, "{\"type\":\"callEnd\",\"data\":{\"messageId\":99}}"), "U1");

        verify(redisUtils).rtcUnlockIfEquals("U1", lockU1);
        verify(redisUtils).rtcUnlockIfEquals("U2", lockU2);
        verify(chatMessageMapper).updateMessageDataInSession(eq(99L), eq(sid), anyString());
    }

    // RTC 信令的会话 id 取双方通话锁里的值，不依赖 md5 生成规则（兼容历史/导入的会话 id）
    @Test
    void rtcSignalUsesSessionIdFromLock() {
        mockFriendAndSession("U1", "U2");
        String legacySid = "legacy-session-id";
        String lockU1 = rtcLockJson(legacySid, "U2");
        String lockU2 = rtcLockJson(legacySid, "U1");
        when(redisUtils.getRtcLock("U1")).thenReturn(lockU1);
        when(redisUtils.getRtcLock("U2")).thenReturn(lockU2);
        when(redisUtils.removeRtcStartTimeIfLockMatches(anyString(), anyString(), eq(legacySid), any())).thenReturn(null);

        service.sendMessage(rtcReq("U2", 0, "{\"type\":\"callEnd\",\"data\":{\"messageId\":99}}"), "U1");

        verify(redisUtils).rtcUnlockIfEquals("U1", lockU1);
        verify(redisUtils).rtcUnlockIfEquals("U2", lockU2);
        verify(redisUtils).removeRtcStartTimeIfLockMatches(eq("U1"), eq(lockU1), eq(legacySid), isNull());
        verify(redisUtils, never()).removeRtcStartTimeIfLockMatches(anyString(), anyString(), eq(userSessionId("U1", "U2")), any());
    }

    // RTC 信令允许超过 2000 字（SDP 完整内容），但普通文本仍限制 2000 字
    @Test
    void rtcSignalContentOver2000AllowedAndTextOver2000Rejected() {
        mockFriendAndSession("U1", "U2");
        String sid = userSessionId("U1", "U2");
        when(redisUtils.getRtcLock("U1")).thenReturn(rtcLockJson(sid, "U2"));
        when(redisUtils.getRtcLock("U2")).thenReturn(rtcLockJson(sid, "U1"));
        String longSdp = "{\"type\":\"offer\",\"data\":{\"sdp\":\"" + "a".repeat(3000) + "\"}}";
        service.sendMessage(rtcReq("U2", 0, longSdp), "U1");
        verify(chatMessageMapper, never()).insert(any(code.dream.zchat.entity.po.ChatMessage.class));

        SendMsgReq textReq = new SendMsgReq();
        textReq.setContactId("U2");
        textReq.setContactType(0);
        textReq.setMessageType(MessageTypeEnum.TEXT.getType());
        textReq.setMessageContent("b".repeat(2001));
        assertThatThrownBy(() -> service.sendMessage(textReq, "U1"))
                .isInstanceOf(AppException.class)
                .hasMessage("消息内容不能超过2000字");
    }

    private void mockCallMessage(Long messageId, String sessionId, String sender, String contact) {
        code.dream.zchat.entity.po.ChatMessage call = new code.dream.zchat.entity.po.ChatMessage();
        call.setMessageId(messageId);
        call.setSessionId(sessionId);
        call.setMessageType(MessageTypeEnum.VIDEO_CALL.getType());
        call.setSendUserId(sender);
        call.setContactId(contact);
        lenient().when(chatMessageMapper.selectById(messageId)).thenReturn(call);
        lenient().when(chatMessageMapper.selectByIdForUpdate(messageId)).thenReturn(call);
    }

    // 双方同时挂断时，后到的“未接通”分支不能覆盖已提交的正常通话记录
    @Test
    void lateRejectCallEndDoesNotOverwriteFinishedCall() {
        mockFriendAndSession("U1", "U2");
        String sid = userSessionId("U1", "U2");
        when(redisUtils.getRtcLock("U1")).thenReturn(rtcLockJson(sid, "U2", 99L));
        when(redisUtils.getRtcLock("U2")).thenReturn(rtcLockJson(sid, "U1", 99L));
        when(redisUtils.removeRtcStartTimeIfLockMatches(anyString(), anyString(), eq(sid), eq(99L)))
                .thenReturn(null);
        code.dream.zchat.entity.po.ChatMessage finished = new code.dream.zchat.entity.po.ChatMessage();
        finished.setMessageId(99L);
        finished.setSessionId(sid);
        finished.setMessageType(MessageTypeEnum.VIDEO_CALL.getType());
        finished.setSendUserId("U1");
        finished.setContactId("U2");
        finished.setData("{\"status\":1,\"duration\":12,\"startTime\":1000}");
        when(chatMessageMapper.selectById(99L)).thenReturn(finished);
        when(chatMessageMapper.selectByIdForUpdate(99L)).thenReturn(finished);

        service.sendMessage(rtcReq("U2", 0, "{\"type\":\"callEnd\",\"data\":{\"messageId\":99}}"), "U1");

        verify(chatMessageMapper, never()).updateMessageDataInSession(anyLong(), anyString(), anyString());
        ArgumentCaptor<ChatMessageRes> pushed = ArgumentCaptor.forClass(ChatMessageRes.class);
        verify(channelContextUtils).sendChatMessage(pushed.capture());
        assertThat(pushed.getValue().getData()).contains("\"status\":1");
    }

    // 接通后延长双方通话锁，避免响铃短锁过期
    @Test
    void establishedExtendsRtcLocks() {
        mockFriendAndSession("U1", "U2");
        String sid = userSessionId("U1", "U2");
        String lockU1 = rtcLockJson(sid, "U2");
        String lockU2 = rtcLockJson(sid, "U1");
        when(redisUtils.getRtcLock("U1")).thenReturn(lockU1);
        when(redisUtils.getRtcLock("U2")).thenReturn(lockU2);
        mockCallMessage(99L, sid, "U1", "U2");

        service.sendMessage(rtcReq("U2", 0, "{\"type\":\"established\",\"data\":{\"messageId\":99}}"), "U1");

        verify(redisUtils).setRtcStartTime(eq(sid), eq(99L));
        verify(redisUtils).rtcExtendIfEquals("U1", lockU1);
        verify(redisUtils).rtcExtendIfEquals("U2", lockU2);
    }

    // established 信令必须双方都有互相指向的通话锁，否则直接拒绝
    @Test
    void establishedWithoutLockPairIgnored() {
        mockFriendAndSession("U1", "U2");
        when(redisUtils.getRtcLock("U1")).thenReturn(null);

        assertThatThrownBy(() -> service.sendMessage(
                rtcReq("U2", 0, "{\"type\":\"established\",\"data\":{\"messageId\":99}}"), "U1"))
                .isInstanceOf(AppException.class)
                .hasMessage("通话不存在");

        verify(redisUtils, never()).setRtcStartTime(anyString(), any());
        verify(redisUtils, never()).rtcUnlockIfEquals(anyString(), anyString());
        verify(redisUtils, never()).rtcExtendIfEquals(anyString(), anyString());
        verify(channelContextUtils, never()).sendChatMessage(any());
    }

    // 群聊不能发送 RTC_SIGNAL，防止群成员向所有在线成员广播伪造信令
    @Test
    void rtcSignalToGroupRejected() {
        assertThatThrownBy(() -> service.sendMessage(
                rtcReq("G1", 1, "{\"type\":\"callEnd\",\"data\":{}}"), "U1"))
                .isInstanceOf(AppException.class)
                .hasMessage("通话不存在");
        verifyNoInteractions(userContactMapper, chatSessionUserMapper, groupMapper);
        verify(channelContextUtils, never()).sendChatMessage(any());
    }

    private SendMsgReq chatRecordReq(String data) {
        SendMsgReq req = new SendMsgReq();
        req.setContactId("U2");
        req.setContactType(0);
        req.setMessageType(MessageTypeEnum.CHAT_RECORD.getType());
        req.setMessageContent("[1条聊天记录]");
        req.setData(data);
        return req;
    }

    // 伪造聊天记录快照里的 fileId 不能发送，防止越权读取别人的文件
    @Test
    void forgedChatRecordFileRejected() {
        mockFriendAndSession("U1", "U2");
        when(chatMessageMapper.selectAccessibleFileIds(any(), eq("U1")))
                .thenReturn(java.util.List.of());

        assertThatThrownBy(() -> service.sendMessage(
                chatRecordReq("{\"messages\":[{\"messageType\":1,\"fileId\":123}]}"), "U1"))
                .isInstanceOf(AppException.class)
                .hasMessage("聊天记录无效");
        verify(chatMessageMapper, never()).insert(any(ChatMessage.class));
        verify(channelContextUtils, never()).sendChatMessage(any());
    }

    // 合法聊天记录快照发送时由服务端打上文件校验标记
    @Test
    void legitimateChatRecordMarksVerified() {
        mockFriendAndSession("U1", "U2");
        when(chatMessageMapper.selectAccessibleFileIds(any(), eq("U1")))
                .thenReturn(java.util.List.of(123));

        service.sendMessage(chatRecordReq("{\"messages\":[{\"messageType\":1,\"fileId\":123}]}"), "U1");

        ArgumentCaptor<ChatMessage> captor = ArgumentCaptor.forClass(ChatMessage.class);
        verify(chatMessageMapper).insert(captor.capture());
        // 一次批量校验，不逐个文件查库
        verify(chatMessageMapper, times(1)).selectAccessibleFileIds(any(), eq("U1"));
        assertThat(cn.hutool.json.JSONUtil.parseObj(captor.getValue().getData()).getInt("fileAccessVerified"))
                .isEqualTo(1);
        verify(channelContextUtils).sendChatMessage(any());
    }

    // 直接发送名片/聊天记录给机器人也要触发“不支持类型”提示
    @Test
    void directCardAndChatRecordToRobotTriggerReply() {
        mockFriendAndSession("U1", "URobot");
        IAiRobotService aiRobotService = mock(IAiRobotService.class);
        when(aiRobotServiceProvider.getIfAvailable()).thenReturn(aiRobotService);
        String sessionId = userSessionId("U1", "URobot");

        SendMsgReq cardReq = new SendMsgReq();
        cardReq.setContactId("URobot");
        cardReq.setContactType(0);
        cardReq.setMessageType(MessageTypeEnum.PERSONAL_CARD.getType());
        cardReq.setMessageContent("[个人名片]");
        cardReq.setData("{\"userId\":\"U2\"}");
        service.sendMessage(cardReq, "U1");

        SendMsgReq recordReq = chatRecordReq("{\"messages\":[{\"messageType\":0,\"messageContent\":\"hi\"}]}");
        recordReq.setContactId("URobot");
        service.sendMessage(recordReq, "U1");

        verify(aiRobotService).triggerReply(eq(sessionId), eq("U1"),
                eq(MessageTypeEnum.PERSONAL_CARD.getType()), isNull(), eq("[个人名片]"), isNull(), isNull());
        verify(aiRobotService).triggerReply(eq(sessionId), eq("U1"),
                eq(MessageTypeEnum.CHAT_RECORD.getType()), isNull(), eq("[1条聊天记录]"), isNull(), isNull());
    }

    // 合并转发里嵌套的聊天记录快照，内层 fileId 也要校验并写入快照文件关系表
    @Test
    void nestedChatRecordFileIsValidatedAndRecorded() {
        mockFriendAndSession("U1", "U2");
        when(chatMessageMapper.selectAccessibleFileIds(any(), eq("U1")))
                .thenReturn(java.util.List.of(456));
        String nested = "{\"messageType\":8,\"messageContent\":\"[1条聊天记录]\","
                + "\"data\":\"{\\\"messages\\\":[{\\\"messageType\\\":1,\\\"fileId\\\":456}]}\"}";

        service.sendMessage(chatRecordReq("{\"messages\":[" + nested + "]}"), "U1");

        verify(chatMessageMapper).insertRecordFile(any(), eq(456));
        verify(channelContextUtils).sendChatMessage(any());
    }

    // 嵌套聊天记录里的未授权 fileId 同样拒绝
    @Test
    void forgedNestedChatRecordFileRejected() {
        mockFriendAndSession("U1", "U2");
        when(chatMessageMapper.selectAccessibleFileIds(any(), eq("U1")))
                .thenReturn(java.util.List.of());
        String nested = "{\"messageType\":8,\"data\":\"{\\\"messages\\\":[{\\\"fileId\\\":789}]}\"}";

        assertThatThrownBy(() -> service.sendMessage(chatRecordReq("{\"messages\":[" + nested + "]}"), "U1"))
                .isInstanceOf(AppException.class)
                .hasMessage("聊天记录无效");
        verify(chatMessageMapper, never()).insert(any(ChatMessage.class));
    }

    // 单聊发送只查一次反向联系人（备注和好友校验复用同一行）
    @Test
    void sendMessageQueriesReverseContactOnce() {
        mockFriendAndSession("U1", "U2");
        SendMsgReq req = new SendMsgReq();
        req.setContactId("U2");
        req.setContactType(0);
        req.setMessageType(MessageTypeEnum.TEXT.getType());
        req.setMessageContent("hi");

        service.sendMessage(req, "U1");

        verify(userContactMapper, times(1)).findByUserIdAndContactId("U2", "U1");
    }

    // RTC 信令 data 类型错误返回业务错误而不是 500，candidates 数组仍允许
    @Test
    void malformedRtcSignalDataRejected() {
        mockFriendAndSession("U1", "U2");
        String sid = userSessionId("U1", "U2");
        when(redisUtils.getRtcLock("U1")).thenReturn(rtcLockJson(sid, "U2"));
        when(redisUtils.getRtcLock("U2")).thenReturn(rtcLockJson(sid, "U1"));

        assertThatThrownBy(() -> service.sendMessage(
                rtcReq("U2", 0, "{\"type\":\"callEnd\",\"data\":\"oops\"}"), "U1"))
                .isInstanceOf(AppException.class)
                .hasMessage("信令格式无效");
        // candidates 的 data 是数组，不能被当作非法信令拒绝
        service.sendMessage(rtcReq("U2", 0, "{\"type\":\"candidates\",\"data\":[{\"candidate\":\"c\"}]}"), "U1");
    }

    // 发起通话后校验失败(如 data 非法 JSON)事务回滚时，必须释放双方通话锁
    @Test
    void failedCallMessageReleasesRtcLocksOnRollback() {
        UserContact contact = new UserContact();
        contact.setUserId("U1");
        contact.setContactId("U2");
        contact.setContactType(0);
        contact.setStatus(1);
        when(userContactMapper.findByUserIdAndContactId("U1", "U2")).thenReturn(contact);
        // 反向联系人行也必须是好友，拨号前会二次校验双方关系
        when(userContactMapper.findByUserIdAndContactId("U2", "U1")).thenReturn(contact);
        ChatSessionUser sessionUser = new ChatSessionUser();
        sessionUser.setSessionId("s1");
        when(chatSessionUserMapper.selectOne(any())).thenReturn(sessionUser);
        when(redisUtils.getHeartbeat("U2")).thenReturn("1");
        when(chatMessageMapper.insert(any(ChatMessage.class))).thenAnswer(inv -> {
            ((ChatMessage) inv.getArgument(0)).setMessageId(50L);
            return 1;
        });
        String lockU1 = rtcLockJson("s1", "U2");
        String lockU2 = rtcLockJson("s1", "U1");
        when(redisUtils.tryRtcLockReturningValue("U1", "s1", "U2", 50L)).thenReturn(lockU1);
        when(redisUtils.tryRtcLockReturningValue("U2", "s1", "U1", 50L)).thenReturn(lockU2);
        // 加锁并提交前发生异常（例如指标/会话更新失败），模拟事务回滚
        doThrow(new RuntimeException("db fail")).when(chatMessageMetricsCollector).recordChatMessage(any());

        SendMsgReq req = new SendMsgReq();
        req.setContactId("U2");
        req.setContactType(0);
        req.setMessageType(MessageTypeEnum.VIDEO_CALL.getType());
        req.setMessageContent("视频通话");

        org.springframework.transaction.support.TransactionSynchronizationManager.initSynchronization();
        try {
            assertThatThrownBy(() -> service.sendMessage(req, "U1"))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessage("db fail");
            // 模拟事务回滚通知
            for (org.springframework.transaction.support.TransactionSynchronization sync :
                    org.springframework.transaction.support.TransactionSynchronizationManager.getSynchronizations()) {
                sync.afterCompletion(org.springframework.transaction.support.TransactionSynchronization.STATUS_ROLLED_BACK);
            }
            verify(redisUtils).rtcUnlockIfEquals("U1", lockU1);
            verify(redisUtils).rtcUnlockIfEquals("U2", lockU2);
        } finally {
            org.springframework.transaction.support.TransactionSynchronizationManager.clearSynchronization();
        }
    }

    // 普通消息 data 带未授权 fileId 必须拒绝，防止借机器人读别人文件
    @Test
    void plainMessageDataWithInaccessibleFileRejected() {
        mockFriendAndSession("U1", "U2");
        when(chatMessageMapper.selectAccessibleFileIds(any(), eq("U1")))
                .thenReturn(java.util.List.of());
        SendMsgReq req = new SendMsgReq();
        req.setContactId("U2");
        req.setContactType(0);
        req.setMessageType(MessageTypeEnum.TEXT.getType());
        req.setMessageContent("看看这张图");
        req.setData("{\"fileId\":123}");

        assertThatThrownBy(() -> service.sendMessage(req, "U1"))
                .isInstanceOf(AppException.class)
                .hasMessage("消息附加数据无效");
        verify(chatMessageMapper, never()).insert(any(ChatMessage.class));
    }

    // data 嵌套结构里的未授权 fileId 同样要校验，防止绕过顶层检查
    @Test
    void nestedDataFileIdAlsoValidated() {
        mockFriendAndSession("U1", "U2");
        when(chatMessageMapper.selectAccessibleFileIds(any(), eq("U1")))
                .thenReturn(java.util.List.of());
        SendMsgReq req = new SendMsgReq();
        req.setContactId("U2");
        req.setContactType(0);
        req.setMessageType(MessageTypeEnum.TEXT.getType());
        req.setMessageContent("看看这张图");
        req.setData("{\"messages\":[{\"fileId\":123}]}");

        assertThatThrownBy(() -> service.sendMessage(req, "U1"))
                .isInstanceOf(AppException.class)
                .hasMessage("消息附加数据无效");
        verify(chatMessageMapper, never()).insert(any(ChatMessage.class));
    }

    // 发送方可访问的 data fileId 通过校验并落库（快照来源文件同样合法）
    @Test
    void accessibleDataFileIdAllowed() {
        mockFriendAndSession("U1", "U2");
        when(chatMessageMapper.selectAccessibleFileIds(any(), eq("U1")))
                .thenReturn(java.util.List.of(123));
        SendMsgReq req = new SendMsgReq();
        req.setContactId("U2");
        req.setContactType(0);
        req.setMessageType(MessageTypeEnum.TEXT.getType());
        req.setMessageContent("看看这张图");
        req.setData("{\"fileId\":123}");

        service.sendMessage(req, "U1");

        verify(chatMessageMapper).insert(any(ChatMessage.class));
    }

    // data 不是 JSON 对象（数组/字符串）应返回业务错误而不是 500
    @Test
    void nonObjectDataRejected() {
        mockFriendAndSession("U1", "U2");
        SendMsgReq req = new SendMsgReq();
        req.setContactId("U2");
        req.setContactType(0);
        req.setMessageType(MessageTypeEnum.TEXT.getType());
        req.setMessageContent("hi");
        req.setData("[1,2]");

        assertThatThrownBy(() -> service.sendMessage(req, "U1"))
                .isInstanceOf(AppException.class)
                .hasMessage("消息附加数据无效");
        verify(chatMessageMapper, never()).insert(any(ChatMessage.class));
    }

    // 单聊发送要求接收方一侧也仍是好友，单删/拉黑后状态不一致时不能继续发送
    @Test
    void sendMessageAfterSingleSideDeleteRejected() {
        mockFriendAndSession("U1", "U2");
        UserContact beDeleted = new UserContact();
        beDeleted.setUserId("U2");
        beDeleted.setContactId("U1");
        beDeleted.setContactType(0);
        beDeleted.setStatus(3);
        when(userContactMapper.findByUserIdAndContactId("U2", "U1")).thenReturn(beDeleted);
        SendMsgReq req = new SendMsgReq();
        req.setContactId("U2");
        req.setContactType(0);
        req.setMessageType(MessageTypeEnum.TEXT.getType());
        req.setMessageContent("hi");

        assertThatThrownBy(() -> service.sendMessage(req, "U1"))
                .isInstanceOf(AppException.class)
                .hasMessage("您与对方不是好友关系");
        verify(chatMessageMapper, never()).insert(any(ChatMessage.class));
    }

    // 快照关系表里的 fileId 也属于可访问文件，不能误拒
    @Test
    void snapshotFileIdInDataAllowed() {
        mockFriendAndSession("U1", "U2");
        when(chatMessageMapper.selectAccessibleFileIds(any(), eq("U1")))
                .thenReturn(java.util.List.of(456));
        SendMsgReq req = new SendMsgReq();
        req.setContactId("U2");
        req.setContactType(0);
        req.setMessageType(MessageTypeEnum.TEXT.getType());
        req.setMessageContent("快照文件");
        req.setData("{\"fileId\":456}");

        service.sendMessage(req, "U1");

        verify(chatMessageMapper).insert(any(ChatMessage.class));
    }

    // 深层嵌套 JSON 应返回业务错误，不能栈溢出
    @Test
    void deeplyNestedDataRejected() {
        mockFriendAndSession("U1", "U2");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 64; i++) {
            sb.append('[');
        }
        sb.append("1");
        for (int i = 0; i < 64; i++) {
            sb.append(']');
        }
        SendMsgReq req = new SendMsgReq();
        req.setContactId("U2");
        req.setContactType(0);
        req.setMessageType(MessageTypeEnum.TEXT.getType());
        req.setMessageContent("deep");
        req.setData("{\"x\":" + sb + "}");

        assertThatThrownBy(() -> service.sendMessage(req, "U1"))
                .isInstanceOf(AppException.class)
                .hasMessage("消息附加数据无效");
        verify(chatMessageMapper, never()).insert(any(ChatMessage.class));
    }

    // 超深 JSON 在 Hutool 解析前就被拒绝，不能栈溢出
    @Test
    void extremelyDeepJsonRejectedBeforeParse() {
        mockFriendAndSession("U1", "U2");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 500; i++) {
            sb.append('[');
        }
        sb.append("1");
        for (int i = 0; i < 500; i++) {
            sb.append(']');
        }
        SendMsgReq req = new SendMsgReq();
        req.setContactId("U2");
        req.setContactType(0);
        req.setMessageType(MessageTypeEnum.TEXT.getType());
        req.setMessageContent("deep");
        req.setData("{\"x\":" + sb + "}");

        assertThatThrownBy(() -> service.sendMessage(req, "U1"))
                .isInstanceOf(AppException.class)
                .hasMessage("消息附加数据无效");
        verify(chatMessageMapper, never()).insert(any(ChatMessage.class));
    }

    // 深层 JSON 藏在 data 字符串里时，外层括号扫描看不到，必须在解析前单独检查
    @Test
    void deeplyNestedJsonStringDataRejectedBeforeParse() {
        mockFriendAndSession("U1", "U2");
        StringBuilder nested = new StringBuilder();
        for (int i = 0; i < 5000; i++) {
            nested.append("{\"a\":");
        }
        nested.append('1');
        for (int i = 0; i < 5000; i++) {
            nested.append('}');
        }
        SendMsgReq req = new SendMsgReq();
        req.setContactId("U2");
        req.setContactType(0);
        req.setMessageType(MessageTypeEnum.TEXT.getType());
        req.setMessageContent("deep nested");
        req.setData(cn.hutool.json.JSONUtil.toJsonStr(
                java.util.Map.of("data", nested.toString())));

        assertThatThrownBy(() -> service.sendMessage(req, "U1"))
                .isInstanceOf(AppException.class)
                .hasMessage("消息附加数据无效");
        verify(chatMessageMapper, never()).insert(any(ChatMessage.class));
    }

    // 重试携带同一个 clientMsgId：直接返回已落库的消息，不重复插入也不重复上传
    @Test
    void retryWithSameClientMsgIdReturnsExistingMessage() {
        User user = new User();
        user.setUserId("U1");
        user.setNickname("u1");
        UserContextUtils.setUser(user);
        try {
            SendMsgReq req = new SendMsgReq();
            req.setClientMsgId("client-1");
            req.setContactId("U2");
            req.setContactType(0);
            req.setMessageType(MessageTypeEnum.TEXT.getType());
            req.setMessageContent("hi");
            ChatMessage existing = new ChatMessage();
            existing.setMessageId(55L);
            existing.setClientMsgId("client-1");
            existing.setSessionId("s1");
            existing.setContactId("U2");
            existing.setContactType(0);
            existing.setMessageType(MessageTypeEnum.TEXT.getType());
            existing.setMessageContent("hi");
            existing.setSendUserId("U1");
            existing.setSendTime(123L);
            existing.setStatus(MessageStatusEnum.SENT.getStatus());
            when(chatMessageMapper.selectByClientMsgId("U1", "client-1")).thenReturn(existing);

            ChatMessageRes res = service.sendMessage(req, "U1");

            assertThat(res.getMessageId()).isEqualTo(55L);
            assertThat(res.getClientMsgId()).isEqualTo("client-1");
            assertThat(res.getSendUserNickname()).isEqualTo("u1");
            verify(chatMessageMapper, never()).insert(any(ChatMessage.class));
            verifyNoInteractions(chatSessionUserMapper, chatFileService);
        } finally {
            UserContextUtils.removeUser();
        }
    }

    // 私聊重试幂等返回时，发送方名称要用接收方设置的备注，与首次发送响应一致
    @Test
    void retryWithSameClientMsgIdForPrivateChatUsesReceiverRemark() {
        User user = new User();
        user.setUserId("U1");
        user.setNickname("u1");
        UserContextUtils.setUser(user);
        try {
            SendMsgReq req = new SendMsgReq();
            req.setClientMsgId("client-1");
            req.setContactId("U2");
            req.setContactType(0);
            req.setMessageType(MessageTypeEnum.TEXT.getType());
            req.setMessageContent("hi");
            ChatMessage existing = new ChatMessage();
            existing.setMessageId(55L);
            existing.setClientMsgId("client-1");
            existing.setSessionId("s1");
            existing.setContactId("U2");
            existing.setContactType(0);
            existing.setMessageType(MessageTypeEnum.TEXT.getType());
            existing.setMessageContent("hi");
            existing.setSendUserId("U1");
            existing.setSendTime(123L);
            existing.setStatus(MessageStatusEnum.SENT.getStatus());
            when(chatMessageMapper.selectByClientMsgId("U1", "client-1")).thenReturn(existing);
            UserContact receiverContact = new UserContact();
            receiverContact.setRemark("老友");
            when(userContactMapper.findByUserIdAndContactId("U2", "U1")).thenReturn(receiverContact);

            ChatMessageRes res = service.sendMessage(req, "U1");

            assertThat(res.getMessageId()).isEqualTo(55L);
            assertThat(res.getSendUserNickname()).isEqualTo("老友");
        } finally {
            UserContextUtils.removeUser();
        }
    }

    // 聊天记录快照里 fileId 为 null（文本消息）应视为无文件；嵌套快照里的合法 fileId 仍校验并落关系表
    @Test
    void chatRecordNullFileIdTreatedAsAbsentAndNestedFilesStillValidated() {
        mockFriendAndSession("U1", "U2");
        when(chatMessageMapper.selectAccessibleFileIds(any(), eq("U1")))
                .thenReturn(java.util.List.of(123, 456));
        String nested = "{\"messageType\":8,\"fileId\":null,\"data\":\"{\\\"messages\\\":["
                + "{\\\"messageType\\\":0,\\\"fileId\\\":null},{\\\"messageType\\\":1,\\\"fileId\\\":456}]}\"}";
        String data = "{\"messages\":[{\"messageType\":0,\"fileId\":null},"
                + "{\"messageType\":1,\"fileId\":123}," + nested + "]}";

        service.sendMessage(chatRecordReq(data), "U1");

        ArgumentCaptor<ChatMessage> captor = ArgumentCaptor.forClass(ChatMessage.class);
        verify(chatMessageMapper).insert(captor.capture());
        assertThat(cn.hutool.json.JSONUtil.parseObj(captor.getValue().getData()).getInt("fileAccessVerified"))
                .isEqualTo(1);
        verify(chatMessageMapper).insertRecordFile(any(), eq(123));
        verify(chatMessageMapper).insertRecordFile(any(), eq(456));
        verify(channelContextUtils).sendChatMessage(any());
    }

    // data 首尾是花括号但 JSON 非法时，返回业务异常而不是 500
    @Test
    void malformedDataJsonRejectedAsBusinessError() {
        mockFriendAndSession("U1", "U2");
        SendMsgReq req = new SendMsgReq();
        req.setContactId("U2");
        req.setContactType(0);
        req.setMessageType(MessageTypeEnum.TEXT.getType());
        req.setMessageContent("hi");
        req.setData("{\"a\":}");

        assertThatThrownBy(() -> service.sendMessage(req, "U1"))
                .isInstanceOf(AppException.class)
                .hasMessage("消息附加数据无效");
        verify(chatMessageMapper, never()).insert(any(ChatMessage.class));
    }

    // 文件消息扣配额后事务回滚要按字节退款
    @Test
    void fileUploadQuotaRefundedOnRollback() {
        mockFriendAndSession("U1", "U2");
        SendMsgReq req = new SendMsgReq();
        req.setContactId("U2");
        req.setContactType(0);
        req.setMessageType(MessageTypeEnum.FILE.getType());
        req.setMessageContent("[文件]");
        req.setFile(new MockMultipartFile("file", "a.txt", "text/plain", new byte[]{1}));
        ChatFileService.PreparedFile prepared = new ChatFileService.PreparedFile(
                "/tmp/a.tmp", "hash", "/tmp", "a.txt", 1L, FileTypeEnum.FILE);
        when(chatFileService.prepare(any(), any(), any())).thenReturn(prepared);
        ChatFile saved = new ChatFile();
        saved.setId(7);
        when(chatFileService.savePrepared(prepared)).thenReturn(saved);
        doThrow(new RuntimeException("metrics down")).when(chatMessageMetricsCollector).recordChatMessage(any());
        doAnswer(invocation -> {
            TransactionCallback<?> callback = invocation.getArgument(0);
            TransactionSynchronizationManager.initSynchronization();
            try {
                return callback.doInTransaction(mock(TransactionStatus.class));
            } catch (RuntimeException e) {
                for (TransactionSynchronization sync : TransactionSynchronizationManager.getSynchronizations()) {
                    sync.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);
                }
                throw e;
            } finally {
                TransactionSynchronizationManager.clearSynchronization();
            }
        }).when(transactionTemplate).execute(any());

        assertThatThrownBy(() -> service.sendMessage(req, "U1"))
                .isInstanceOf(RuntimeException.class)
                .hasMessage("metrics down");

        ArgumentCaptor<String> quotaKeyCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> reservationCaptor = ArgumentCaptor.forClass(String.class);
        verify(redisUtils).tryAddQuota(quotaKeyCaptor.capture(), reservationCaptor.capture(),
                eq(1L), anyLong(), anyLong());
        String quotaKey = quotaKeyCaptor.getValue();
        String reservation = reservationCaptor.getValue();
        assertThat(quotaKey).startsWith("quota:upload:minute:U1");
        assertThat(reservation).startsWith(quotaKey + ":refund:");
        verify(redisUtils).refundQuota(quotaKey, reservation, 1L);
        verify(chatFileService).discard(prepared);
    }

    // 同一 clientMsgId 被复用到别的联系人时拒绝，不能把旧消息冒充成新发送
    @Test
    void clientMsgIdReusedForAnotherContactRejected() {
        User user = new User();
        user.setUserId("U1");
        user.setNickname("u1");
        UserContextUtils.setUser(user);
        try {
            SendMsgReq req = new SendMsgReq();
            req.setClientMsgId("client-1");
            req.setContactId("U3");
            req.setContactType(0);
            req.setMessageType(MessageTypeEnum.TEXT.getType());
            req.setMessageContent("hi");
            ChatMessage existing = new ChatMessage();
            existing.setMessageId(55L);
            existing.setContactId("U2");
            existing.setContactType(0);
            when(chatMessageMapper.selectByClientMsgId("U1", "client-1")).thenReturn(existing);

            assertThatThrownBy(() -> service.sendMessage(req, "U1"))
                    .isInstanceOf(AppException.class)
                    .hasMessage("消息标识重复");
            verify(chatMessageMapper, never()).insert(any(ChatMessage.class));
        } finally {
            UserContextUtils.removeUser();
        }
    }

    // 上传流量超出配额时在落盘前拒绝，不写临时文件也不插入消息
    @Test
    void fileUploadOverQuotaRejectedAndTempDiscarded() {
        mockFriendAndSession("U1", "U2");
        SendMsgReq req = new SendMsgReq();
        req.setContactId("U2");
        req.setContactType(0);
        req.setMessageType(MessageTypeEnum.FILE.getType());
        req.setMessageContent("[文件]");
        req.setFile(new MockMultipartFile("file", "a.txt", "text/plain", new byte[]{1}));
        when(redisUtils.tryAddQuota(anyString(), anyString(), anyLong(), anyLong(), anyLong())).thenReturn(false);

        assertThatThrownBy(() -> service.sendMessage(req, "U1"))
                .isInstanceOf(AppException.class)
                .hasMessage("上传内容过多，请稍后再试");
        verify(chatMessageMapper, never()).insert(any(ChatMessage.class));
        verify(chatFileService, never()).prepare(any(), any(), any());
        verify(redisUtils, never()).refundQuota(anyString(), anyString(), anyLong());
    }

    // 并发重试：插入撞唯一索引回滚后，重新查询并返回先提交的那条消息
    @Test
    void concurrentRetryDuplicateKeyReturnsExistingMessage() {
        User user = new User();
        user.setUserId("U1");
        user.setNickname("u1");
        UserContextUtils.setUser(user);
        try {
            mockFriendAndSession("U1", "U2");
            doThrow(new DuplicateKeyException("dup")).when(transactionTemplate).execute(any());
            SendMsgReq req = new SendMsgReq();
            req.setClientMsgId("client-1");
            req.setContactId("U2");
            req.setContactType(0);
            req.setMessageType(MessageTypeEnum.TEXT.getType());
            req.setMessageContent("hi");
            ChatMessage existing = new ChatMessage();
            existing.setMessageId(55L);
            existing.setClientMsgId("client-1");
            existing.setSessionId("s1");
            existing.setContactId("U2");
            existing.setContactType(0);
            existing.setMessageType(MessageTypeEnum.TEXT.getType());
            existing.setMessageContent("hi");
            existing.setSendUserId("U1");
            existing.setSendTime(123L);
            existing.setStatus(MessageStatusEnum.SENT.getStatus());
            when(chatMessageMapper.selectByClientMsgId("U1", "client-1")).thenReturn(null, existing);

            ChatMessageRes res = service.sendMessage(req, "U1");

            assertThat(res.getMessageId()).isEqualTo(55L);
            assertThat(res.getSendUserNickname()).isEqualTo("u1");
            verify(chatMessageMapper, never()).insert(any(ChatMessage.class));
        } finally {
            UserContextUtils.removeUser();
        }
    }

    // 并发重试撞唯一键时在插入阶段失败，不能多扣上传配额
    @Test
    void concurrentFileRetryDoesNotChargeUploadQuota() {
        User user = new User();
        user.setUserId("U1");
        user.setNickname("u1");
        UserContextUtils.setUser(user);
        try {
            mockFriendAndSession("U1", "U2");
            SendMsgReq req = new SendMsgReq();
            req.setClientMsgId("file-1");
            req.setContactId("U2");
            req.setContactType(0);
            req.setMessageType(MessageTypeEnum.FILE.getType());
            req.setMessageContent("[文件]");
            req.setFile(new MockMultipartFile("file", "a.txt", "text/plain", new byte[]{1}));
            ChatFileService.PreparedFile prepared = new ChatFileService.PreparedFile(
                    "/tmp/a.tmp", "hash", "/tmp", "a.txt", 1L, FileTypeEnum.FILE);
            when(chatFileService.prepare(any(), any(), any())).thenReturn(prepared);
            ChatFile saved = new ChatFile();
            saved.setId(7);
            when(chatFileService.savePrepared(prepared)).thenReturn(saved);
            when(chatMessageMapper.insert(any(ChatMessage.class))).thenThrow(new DuplicateKeyException("dup"));
            ChatMessage existing = new ChatMessage();
            existing.setMessageId(88L);
            existing.setClientMsgId("file-1");
            existing.setSessionId("s1");
            existing.setContactId("U2");
            existing.setContactType(0);
            existing.setMessageType(MessageTypeEnum.FILE.getType());
            existing.setSendUserId("U1");
            existing.setSendTime(123L);
            existing.setStatus(MessageStatusEnum.SENT.getStatus());
            when(chatMessageMapper.selectByClientMsgId("U1", "file-1")).thenReturn(null, existing);

            ChatMessageRes res = service.sendMessage(req, "U1");

            assertThat(res.getMessageId()).isEqualTo(88L);
            verify(redisUtils).tryAddQuota(anyString(), anyString(), anyLong(), anyLong(), anyLong());
            verify(redisUtils).refundQuota(anyString(), anyString(), eq(1L));
            verify(chatFileService).discard(prepared);
        } finally {
            UserContextUtils.removeUser();
        }
    }

    // 群聊重试幂等返回时使用发送者在该群的群昵称
    @Test
    void retryWithSameClientMsgIdForGroupUsesGroupNickname() {
        User user = new User();
        user.setUserId("U1");
        user.setNickname("u1");
        UserContextUtils.setUser(user);
        try {
            SendMsgReq req = new SendMsgReq();
            req.setClientMsgId("client-1");
            req.setContactId("G1");
            req.setContactType(1);
            req.setMessageType(MessageTypeEnum.TEXT.getType());
            req.setMessageContent("hi");
            ChatMessage existing = new ChatMessage();
            existing.setMessageId(66L);
            existing.setClientMsgId("client-1");
            existing.setSessionId("g1");
            existing.setContactId("G1");
            existing.setContactType(1);
            existing.setMessageType(MessageTypeEnum.TEXT.getType());
            existing.setMessageContent("hi");
            existing.setSendUserId("U1");
            existing.setSendTime(123L);
            existing.setStatus(MessageStatusEnum.SENT.getStatus());
            when(chatMessageMapper.selectByClientMsgId("U1", "client-1")).thenReturn(existing);
            UserContact contact = new UserContact();
            contact.setGroupNickname("老张");
            when(userContactMapper.findByUserIdAndContactId("U1", "G1")).thenReturn(contact);

            ChatMessageRes res = service.sendMessage(req, "U1");

            assertThat(res.getMessageId()).isEqualTo(66L);
            assertThat(res.getSendUserNickname()).isEqualTo("老张");
        } finally {
            UserContextUtils.removeUser();
        }
    }

    // 事务内发送群消息先锁定群行，避免与解散并发
    @Test
    void groupSendLocksGroupRowInActiveTransaction() {
        User user = new User();
        user.setUserId("U1");
        user.setNickname("u1");
        UserContextUtils.setUser(user);
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            UserContact groupContact = new UserContact();
            groupContact.setUserId("U1");
            groupContact.setContactId("G1");
            groupContact.setContactType(1);
            groupContact.setStatus(1);
            when(userContactMapper.findByUserIdAndContactId("U1", "G1")).thenReturn(groupContact);
            ChatSessionUser sessionUser = new ChatSessionUser();
            sessionUser.setSessionId("g1");
            when(chatSessionUserMapper.selectOne(any())).thenReturn(sessionUser);
            Group group = new Group();
            group.setGroupId("G1");
            group.setStatus(GroupStatusEnum.NORMAL.getStatus());
            when(groupMapper.selectByIdForUpdate("G1")).thenReturn(group);
            when(chatMessageMapper.insert(any(ChatMessage.class))).thenAnswer(invocation -> {
                ((ChatMessage) invocation.getArgument(0)).setMessageId(50L);
                return 1;
            });
            SendMsgReq req = new SendMsgReq();
            req.setContactId("G1");
            req.setContactType(1);
            req.setMessageType(MessageTypeEnum.TEXT.getType());
            req.setMessageContent("hi");

            service.sendMessage(req, "U1");

            verify(groupMapper).selectByIdForUpdate("G1");
            verify(groupMapper, never()).selectById("G1");
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
            UserContextUtils.removeUser();
        }
    }

    @Test
    void blockerCanSendTextToBlockedFriend() {
        mockFriendAndSession("U1", "U2");
        when(userContactMapper.findByUserIdAndContactId("U1", "U2"))
                .thenReturn(contactRow("U1", "U2", 4));
        when(userContactMapper.findByUserIdAndContactId("U2", "U1"))
                .thenReturn(contactRow("U2", "U1", 5));
        SendMsgReq req = new SendMsgReq();
        req.setContactId("U2");
        req.setContactType(0);
        req.setMessageType(MessageTypeEnum.TEXT.getType());
        req.setMessageContent("hi");

        service.sendMessage(req, "U1");

        verify(chatMessageMapper).insert(any(ChatMessage.class));
        verify(channelContextUtils).sendChatMessage(any());
    }

    @Test
    void blockedFriendSendRejectedWithWechatNotice() {
        mockFriendAndSession("U1", "U2");
        when(userContactMapper.findByUserIdAndContactId("U1", "U2"))
                .thenReturn(contactRow("U1", "U2", 5));
        SendMsgReq req = new SendMsgReq();
        req.setContactId("U2");
        req.setContactType(0);
        req.setMessageType(MessageTypeEnum.TEXT.getType());
        req.setMessageContent("hi");

        assertThatThrownBy(() -> service.sendMessage(req, "U1"))
                .isInstanceOf(AppException.class)
                .hasMessage("消息已发出，但被对方拒收了");
        verify(chatMessageMapper, never()).insert(any(ChatMessage.class));
        verify(channelContextUtils, never()).sendChatMessage(any());
    }

    @Test
    void blockerCannotCallBlockedFriend() {
        mockFriendAndSession("U1", "U2");
        when(userContactMapper.findByUserIdAndContactId("U1", "U2"))
                .thenReturn(contactRow("U1", "U2", 4));
        when(userContactMapper.findByUserIdAndContactId("U2", "U1"))
                .thenReturn(contactRow("U2", "U1", 5));
        SendMsgReq req = new SendMsgReq();
        req.setContactId("U2");
        req.setContactType(0);
        req.setMessageType(MessageTypeEnum.VIDEO_CALL.getType());
        req.setMessageContent("视频通话");

        assertThatThrownBy(() -> service.sendMessage(req, "U1"))
                .isInstanceOf(AppException.class)
                .hasMessage("你已将对方拉黑");
        verify(chatMessageMapper, never()).insert(any(ChatMessage.class));
        verify(channelContextUtils, never()).sendChatMessage(any());
    }

    @Test
    void blockedFriendCannotCallBlocker() {
        mockFriendAndSession("U1", "U2");
        when(userContactMapper.findByUserIdAndContactId("U1", "U2"))
                .thenReturn(contactRow("U1", "U2", 5));
        SendMsgReq req = new SendMsgReq();
        req.setContactId("U2");
        req.setContactType(0);
        req.setMessageType(MessageTypeEnum.VOICE_CALL.getType());
        req.setMessageContent("语音通话");

        assertThatThrownBy(() -> service.sendMessage(req, "U1"))
                .isInstanceOf(AppException.class)
                .hasMessage("对方已将你拉黑");
        verify(chatMessageMapper, never()).insert(any(ChatMessage.class));
        verify(channelContextUtils, never()).sendChatMessage(any());
    }

    @Test
    void rtcSignalAfterBlockRejected() {
        mockFriendAndSession("U1", "U2");
        when(userContactMapper.findByUserIdAndContactId("U1", "U2"))
                .thenReturn(contactRow("U1", "U2", 4));

        assertThatThrownBy(() -> service.sendMessage(
                rtcReq("U2", 0, "{\"type\":\"offer\",\"data\":{}}"), "U1"))
                .isInstanceOf(AppException.class)
                .hasMessage("您与对方不是好友关系");
        verify(chatMessageMapper, never()).insert(any(ChatMessage.class));
    }

    private UserContact contactRow(String userId, String contactId, int status) {
        UserContact contact = new UserContact();
        contact.setUserId(userId);
        contact.setContactId(contactId);
        contact.setContactType(0);
        contact.setStatus(status);
        return contact;
    }

    // ===== 引用回复与 @ 提及 =====

    private void mockGroupSend(String senderId, String groupId) {
        UserContact senderGroup = new UserContact();
        senderGroup.setUserId(senderId);
        senderGroup.setContactId(groupId);
        senderGroup.setContactType(1);
        senderGroup.setStatus(1);
        senderGroup.setCreateTime(1000L);
        lenient().when(userContactMapper.findByUserIdAndContactId(senderId, groupId)).thenReturn(senderGroup);
        ChatSessionUser su = new ChatSessionUser();
        su.setSessionId("sg1");
        lenient().when(chatSessionUserMapper.selectOne(any())).thenReturn(su);
        Group group = new Group();
        group.setGroupId(groupId);
        group.setStatus(GroupStatusEnum.NORMAL.getStatus());
        lenient().when(groupMapper.selectById(groupId)).thenReturn(group);
        User sender = new User();
        sender.setUserId(senderId);
        sender.setNickname("sender");
        lenient().when(userMapper.selectById(senderId)).thenReturn(sender);
    }

    private SendMsgReq textReq(String contactId, int contactType, String content, String data) {
        SendMsgReq req = new SendMsgReq();
        req.setContactId(contactId);
        req.setContactType(contactType);
        req.setMessageType(MessageTypeEnum.TEXT.getType());
        req.setMessageContent(content);
        req.setData(data);
        return req;
    }

    private ChatMessageRes sourceMessage(long id, String sessionId, String content, int status, long sendTime) {
        ChatMessageRes res = new ChatMessageRes();
        res.setMessageId(id);
        res.setSessionId(sessionId);
        res.setMessageType(MessageTypeEnum.TEXT.getType());
        res.setMessageContent(content);
        res.setSendUserId("U2");
        res.setSendUserNickname("张三");
        res.setSendTime(sendTime);
        res.setStatus(status);
        return res;
    }

    private ChatMessage captureInserted() {
        ArgumentCaptor<ChatMessage> captor = ArgumentCaptor.forClass(ChatMessage.class);
        verify(chatMessageMapper).insert(captor.capture());
        return captor.getValue();
    }

    @Test
    void replySnapshotGeneratedFromServerMessage() {
        mockFriendAndSession("U1", "U2");
        String sessionId = userSessionId("U1", "U2");
        when(chatMessageMapper.selectChatMessageById(55L, "U1"))
                .thenReturn(sourceMessage(55, sessionId, "x".repeat(120), MessageStatusEnum.SENT.getStatus(), 2000L));

        service.sendMessage(textReq("U2", 0, "回复你", "{\"reply\":{\"messageId\":55}}"), "U1");

        ChatMessage inserted = captureInserted();
        cn.hutool.json.JSONObject data = cn.hutool.json.JSONUtil.parseObj(inserted.getData());
        cn.hutool.json.JSONObject reply = data.getJSONObject("reply");
        assertThat(reply.getLong("messageId")).isEqualTo(55L);
        assertThat(reply.getStr("sendUserId")).isEqualTo("U2");
        assertThat(reply.getStr("sendUserName")).isEqualTo("张三");
        assertThat(reply.getInt("messageType")).isEqualTo(0);
        assertThat(reply.getStr("content")).hasSize(100);
    }

    @Test
    void replyWithClientForgedSnapshotOverwritten() {
        mockFriendAndSession("U1", "U2");
        String sessionId = userSessionId("U1", "U2");
        when(chatMessageMapper.selectChatMessageById(55L, "U1"))
                .thenReturn(sourceMessage(55, sessionId, "原文", MessageStatusEnum.SENT.getStatus(), 2000L));

        service.sendMessage(textReq("U2", 0, "回复你",
                "{\"reply\":{\"messageId\":55,\"content\":\"伪造\",\"sendUserName\":\"假名\"}}"), "U1");

        ChatMessage inserted = captureInserted();
        cn.hutool.json.JSONObject reply =
                cn.hutool.json.JSONUtil.parseObj(inserted.getData()).getJSONObject("reply");
        assertThat(reply.getStr("content")).isEqualTo("原文");
        assertThat(reply.getStr("sendUserName")).isEqualTo("张三");
    }

    @Test
    void replyMalformedRejected() {
        mockFriendAndSession("U1", "U2");

        assertThatThrownBy(() -> service.sendMessage(
                textReq("U2", 0, "回复你", "{\"reply\":{\"messageId\":\"abc\"}}"), "U1"))
                .isInstanceOf(AppException.class)
                .hasMessage("引用的消息不存在或已撤回");
        verify(chatMessageMapper, never()).insert(any(ChatMessage.class));
    }

    @Test
    void replyToMessageInOtherSessionRejected() {
        mockFriendAndSession("U1", "U2");
        when(chatMessageMapper.selectChatMessageById(55L, "U1"))
                .thenReturn(sourceMessage(55, "other-session", "原文", MessageStatusEnum.SENT.getStatus(), 2000L));

        assertThatThrownBy(() -> service.sendMessage(
                textReq("U2", 0, "回复你", "{\"reply\":{\"messageId\":55}}"), "U1"))
                .isInstanceOf(AppException.class)
                .hasMessage("引用的消息不存在或已撤回");
        verify(chatMessageMapper, never()).insert(any(ChatMessage.class));
    }

    @Test
    void replyToRecalledMessageRejected() {
        mockFriendAndSession("U1", "U2");
        String sessionId = userSessionId("U1", "U2");
        when(chatMessageMapper.selectChatMessageById(55L, "U1"))
                .thenReturn(sourceMessage(55, sessionId, "原文", MessageStatusEnum.RECALLED.getStatus(), 2000L));

        assertThatThrownBy(() -> service.sendMessage(
                textReq("U2", 0, "回复你", "{\"reply\":{\"messageId\":55}}"), "U1"))
                .isInstanceOf(AppException.class)
                .hasMessage("引用的消息不存在或已撤回");
        verify(chatMessageMapper, never()).insert(any(ChatMessage.class));
    }

    @Test
    void replyToSystemNoticeRejected() {
        mockFriendAndSession("U1", "U2");
        String sessionId = userSessionId("U1", "U2");
        ChatMessageRes notice = sourceMessage(55, sessionId, "系统消息", MessageStatusEnum.SENT.getStatus(), 2000L);
        notice.setMessageType(MessageTypeEnum.SYSTEM_NOTICE.getType());
        when(chatMessageMapper.selectChatMessageById(55L, "U1")).thenReturn(notice);

        assertThatThrownBy(() -> service.sendMessage(
                textReq("U2", 0, "回复你", "{\"reply\":{\"messageId\":55}}"), "U1"))
                .isInstanceOf(AppException.class)
                .hasMessage("引用的消息不存在或已撤回");
        verify(chatMessageMapper, never()).insert(any(ChatMessage.class));
    }

    @Test
    void replyToMessageBeforeGroupJoinRejected() {
        mockGroupSend("U1", "G1");
        when(chatMessageMapper.selectChatMessageById(55L, "U1"))
                .thenReturn(sourceMessage(55, "sg1", "入群前的消息", MessageStatusEnum.SENT.getStatus(), 500L));

        assertThatThrownBy(() -> service.sendMessage(
                textReq("G1", 1, "回复你", "{\"reply\":{\"messageId\":55}}"), "U1"))
                .isInstanceOf(AppException.class)
                .hasMessage("引用的消息不存在或已撤回");
        verify(chatMessageMapper, never()).insert(any(ChatMessage.class));
    }

    @Test
    void mentionValidGroupMembersStored() {
        mockGroupSend("U1", "G1");
        mockGroupMember("U2", "G1", 1);
        mockGroupMember("U3", "G1", 1);

        service.sendMessage(textReq("G1", 1, "@张三 @李四 看这里",
                "{\"atUserIds\":[\"U2\",\"U3\",\"U2\"],\"atNames\":{\"U2\":\"张三\",\"U3\":\"李四\"},\"atAll\":true}"), "U1");

        ChatMessage inserted = captureInserted();
        cn.hutool.json.JSONObject data = cn.hutool.json.JSONUtil.parseObj(inserted.getData());
        assertThat(data.getJSONArray("atUserIds")).hasSize(2).containsExactly("U2", "U3");
        assertThat(data.getJSONObject("atNames").getStr("U2")).isEqualTo("张三");
        assertThat(data.getBool("atAll")).isTrue();
    }

    private void mockGroupMember(String memberId, String groupId, int status) {
        UserContact member = new UserContact();
        member.setUserId(memberId);
        member.setContactId(groupId);
        member.setContactType(1);
        member.setStatus(status);
        lenient().when(userContactMapper.findByUserIdAndContactId(memberId, groupId)).thenReturn(member);
    }

    @Test
    void mentionNonMemberRejected() {
        mockGroupSend("U1", "G1");

        assertThatThrownBy(() -> service.sendMessage(
                textReq("G1", 1, "@U9 hi", "{\"atUserIds\":[\"U9\"]}"), "U1"))
                .isInstanceOf(AppException.class)
                .hasMessage("被@的用户不在群聊中");
        verify(chatMessageMapper, never()).insert(any(ChatMessage.class));
    }

    @Test
    void mentionOverLimitRejected() {
        mockGroupSend("U1", "G1");
        StringBuilder ids = new StringBuilder("[");
        for (int i = 0; i < 21; i++) {
            if (i > 0) ids.append(',');
            ids.append("\"U").append(i + 2).append("\"");
        }
        ids.append(']');

        assertThatThrownBy(() -> service.sendMessage(
                textReq("G1", 1, "hi", "{\"atUserIds\":" + ids + "}"), "U1"))
                .isInstanceOf(AppException.class)
                .hasMessage("提及用户无效");
        verify(chatMessageMapper, never()).insert(any(ChatMessage.class));
    }

    @Test
    void mentionInvalidElementRejected() {
        mockGroupSend("U1", "G1");

        assertThatThrownBy(() -> service.sendMessage(
                textReq("G1", 1, "hi", "{\"atUserIds\":[\"U2\",3]}"), "U1"))
                .isInstanceOf(AppException.class)
                .hasMessage("提及用户无效");
        verify(chatMessageMapper, never()).insert(any(ChatMessage.class));
    }

    @Test
    void mentionFieldsStrippedForSingleChat() {
        mockFriendAndSession("U1", "U2");

        service.sendMessage(textReq("U2", 0, "hi",
                "{\"atUserIds\":[\"U2\"],\"atNames\":{\"U2\":\"张三\"},\"atAll\":true}"), "U1");

        ChatMessage inserted = captureInserted();
        cn.hutool.json.JSONObject data = cn.hutool.json.JSONUtil.parseObj(inserted.getData());
        assertThat(data.containsKey("atUserIds")).isFalse();
        assertThat(data.containsKey("atNames")).isFalse();
        assertThat(data.containsKey("atAll")).isFalse();
    }

    @Test
    void mentionFieldsStrippedForNonTextMessage() {
        mockFriendAndSession("U1", "U2");
        SendMsgReq req = new SendMsgReq();
        req.setContactId("U2");
        req.setContactType(0);
        req.setMessageType(MessageTypeEnum.PERSONAL_CARD.getType());
        req.setMessageContent("[名片]");
        req.setData("{\"userId\":\"U2\",\"atUserIds\":[\"U2\"],\"atAll\":true}");

        service.sendMessage(req, "U1");

        ChatMessage inserted = captureInserted();
        cn.hutool.json.JSONObject data = cn.hutool.json.JSONUtil.parseObj(inserted.getData());
        assertThat(data.getStr("userId")).isEqualTo("U2");
        assertThat(data.containsKey("atUserIds")).isFalse();
        assertThat(data.containsKey("atAll")).isFalse();
    }
}
