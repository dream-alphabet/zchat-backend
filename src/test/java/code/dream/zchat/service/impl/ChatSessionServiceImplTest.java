package code.dream.zchat.service.impl;

import code.dream.zchat.collector.ChatMessageMetricsCollector;
import code.dream.zchat.entity.enums.GroupStatusEnum;
import code.dream.zchat.entity.po.ChatMessage;
import code.dream.zchat.entity.po.ChatSessionUser;
import code.dream.zchat.entity.po.Group;
import code.dream.zchat.entity.po.User;
import code.dream.zchat.entity.po.UserContact;
import code.dream.zchat.entity.req.chat.SendMsgReq;
import code.dream.zchat.entity.enums.MessageTypeEnum;
import code.dream.zchat.exception.AppException;
import code.dream.zchat.mapper.*;
import code.dream.zchat.service.ChatFileService;
import code.dream.zchat.service.ai.IAiRobotService;
import code.dream.zchat.utils.RedisUtils;
import code.dream.zchat.utils.StringTools;
import code.dream.zchat.websocket.utils.ChannelContextUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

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
        service = new ChatSessionServiceImpl(chatSessionUserMapper, userContactMapper, chatMessageMapper,
                chatFileService, channelContextUtils, userMapper, groupMapper,
                chatSessionMapper, chatMessageMetricsCollector, redisUtils, aiRobotServiceProvider,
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
        verify(redisUtils, never()).removeRtcStartTime(anyString());
        verify(channelContextUtils, never()).sendChatMessage(any());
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
        verify(redisUtils, never()).removeRtcStartTime(anyString());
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
        when(redisUtils.removeRtcStartTime(sid))
                .thenReturn("{\"messageId\":99,\"startTime\":1000}");
        mockCallMessage(99L, sid, "U1", "U2");

        service.sendMessage(rtcReq("U2", 0, "{\"type\":\"callEnd\",\"data\":{\"messageId\":99}}"), "U1");

        verify(redisUtils).rtcUnlockIfEquals("U1", lockU1);
        verify(redisUtils).rtcUnlockIfEquals("U2", lockU2);
        verify(chatMessageMapper).updateMessageDataInSession(eq(99L), eq(sid), anyString());
        verify(channelContextUtils).sendChatMessageToUser(any(), eq("U1"));
        verify(channelContextUtils).sendChatMessage(any());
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
        verify(redisUtils, never()).removeRtcStartTime(anyString());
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
        when(redisUtils.removeRtcStartTime(sid)).thenReturn(null);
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
        when(redisUtils.removeRtcStartTime(legacySid)).thenReturn(null);

        service.sendMessage(rtcReq("U2", 0, "{\"type\":\"callEnd\",\"data\":{\"messageId\":99}}"), "U1");

        verify(redisUtils).rtcUnlockIfEquals("U1", lockU1);
        verify(redisUtils).rtcUnlockIfEquals("U2", lockU2);
        verify(redisUtils).removeRtcStartTime(legacySid);
        verify(redisUtils, never()).removeRtcStartTime(userSessionId("U1", "U2"));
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
        when(chatMessageMapper.selectDirectAccessibleFileIds(any(), eq("U1")))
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
        when(chatMessageMapper.selectDirectAccessibleFileIds(any(), eq("U1")))
                .thenReturn(java.util.List.of(123));

        service.sendMessage(chatRecordReq("{\"messages\":[{\"messageType\":1,\"fileId\":123}]}"), "U1");

        ArgumentCaptor<ChatMessage> captor = ArgumentCaptor.forClass(ChatMessage.class);
        verify(chatMessageMapper).insert(captor.capture());
        // 一次批量校验，不逐个文件查库
        verify(chatMessageMapper, times(1)).selectDirectAccessibleFileIds(any(), eq("U1"));
        assertThat(cn.hutool.json.JSONUtil.parseObj(captor.getValue().getData()).getInt("fileAccessVerified"))
                .isEqualTo(1);
        verify(channelContextUtils).sendChatMessage(any());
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
}
