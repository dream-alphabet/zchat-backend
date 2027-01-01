package code.dream.zchat.service.impl;

import code.dream.zchat.entity.enums.MessageStatusEnum;
import code.dream.zchat.entity.enums.MessageTypeEnum;
import code.dream.zchat.entity.po.ChatFavorite;
import code.dream.zchat.entity.po.ChatRecordFile;
import code.dream.zchat.entity.po.ChatSessionUser;
import code.dream.zchat.entity.po.User;
import code.dream.zchat.entity.po.UserContact;
import code.dream.zchat.entity.res.chat.ChatFavoriteRes;
import code.dream.zchat.entity.res.chat.ChatMessageRes;
import code.dream.zchat.entity.res.common.PageRes;
import code.dream.zchat.exception.AppException;
import code.dream.zchat.mapper.ChatFavoriteMapper;
import code.dream.zchat.mapper.ChatMessageMapper;
import code.dream.zchat.mapper.ChatSessionUserMapper;
import code.dream.zchat.mapper.UserContactMapper;
import code.dream.zchat.utils.UserContextUtils;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ChatFavoriteServiceImplTest {
    @Mock
    ChatFavoriteMapper chatFavoriteMapper;
    @Mock
    ChatMessageMapper chatMessageMapper;
    @Mock
    ChatSessionUserMapper chatSessionUserMapper;
    @Mock
    UserContactMapper userContactMapper;

    ChatFavoriteServiceImpl service;

    @BeforeEach
    void setUp() {
        org.apache.ibatis.builder.MapperBuilderAssistant assistant =
                new org.apache.ibatis.builder.MapperBuilderAssistant(
                        new com.baomidou.mybatisplus.core.MybatisConfiguration(), "");
        com.baomidou.mybatisplus.core.metadata.TableInfoHelper.initTableInfo(assistant, ChatSessionUser.class);
        com.baomidou.mybatisplus.core.metadata.TableInfoHelper.initTableInfo(assistant, UserContact.class);
        service = new ChatFavoriteServiceImpl(chatFavoriteMapper, chatMessageMapper,
                chatSessionUserMapper, userContactMapper);
        User user = new User();
        user.setUserId("U1");
        UserContextUtils.setUser(user);
        lenient().when(chatMessageMapper.selectChatMessagesByIds(any(), eq("U1"))).thenReturn(List.of());
        lenient().when(chatSessionUserMapper.selectList(any())).thenReturn(List.of(sessionUser(0L)));
        lenient().when(userContactMapper.selectList(any())).thenReturn(List.of());
        lenient().when(chatFavoriteMapper.selectMessageIdsByUser(eq("U1"), any())).thenReturn(List.of());
        lenient().when(chatMessageMapper.selectRecordFilesByMessageIds(any())).thenReturn(List.of());
        lenient().when(chatFavoriteMapper.insert(any(ChatFavorite.class))).thenAnswer(invocation -> {
            ChatFavorite favorite = invocation.getArgument(0);
            favorite.setId(5L);
            return 1;
        });
    }

    @AfterEach
    void tearDown() {
        UserContextUtils.removeUser();
    }

    private ChatSessionUser sessionUser(Long clearTime) {
        ChatSessionUser sessionUser = new ChatSessionUser();
        sessionUser.setUserId("U1");
        sessionUser.setSessionId("s1");
        sessionUser.setClearTime(clearTime);
        return sessionUser;
    }

    private ChatMessageRes message() {
        ChatMessageRes message = new ChatMessageRes();
        message.setMessageId(10L);
        message.setSessionId("s1");
        message.setMessageType(MessageTypeEnum.TEXT.getType());
        message.setMessageContent("hello");
        message.setSendUserId("U2");
        message.setSendUserNickname("小明");
        message.setSendTime(1000L);
        message.setContactId("U2");
        message.setContactType(0);
        message.setStatus(MessageStatusEnum.SENT.getStatus());
        return message;
    }

    private void stubMessages(ChatMessageRes... messages) {
        when(chatMessageMapper.selectChatMessagesByIds(any(), eq("U1"))).thenReturn(List.of(messages));
    }

    private ChatRecordFile recordFile(Long messageId, Integer fileId) {
        ChatRecordFile recordFile = new ChatRecordFile();
        recordFile.setMessageId(messageId);
        recordFile.setFileId(fileId);
        return recordFile;
    }

    @Test
    void addStoresSnapshotOfMessage() {
        stubMessages(message());

        service.add(List.of(10L));

        ArgumentCaptor<ChatFavorite> captor = ArgumentCaptor.forClass(ChatFavorite.class);
        verify(chatFavoriteMapper).insert(captor.capture());
        ChatFavorite saved = captor.getValue();
        assertThat(saved.getUserId()).isEqualTo("U1");
        assertThat(saved.getMessageId()).isEqualTo(10L);
        assertThat(saved.getMessageContent()).isEqualTo("hello");
        assertThat(saved.getSendUserNickname()).isEqualTo("小明");
        assertThat(saved.getSendTime()).isEqualTo(1000L);
        assertThat(saved.getCreateTime()).isNotNull();
        verify(chatFavoriteMapper, never()).insertFiles(any(), any());
    }

    @Test
    void addDeduplicatesSameMessageIdInRequest() {
        stubMessages(message());

        service.add(List.of(10L, 10L));

        verify(chatFavoriteMapper, times(1)).insert(any(ChatFavorite.class));
    }

    @Test
    void addFileMessageLinksSnapshotFile() {
        ChatMessageRes message = message();
        message.setMessageType(MessageTypeEnum.FILE.getType());
        message.setFileId(33);
        message.setFileName("a.jpg");
        message.setFileType(0);
        message.setFileSize(1234L);
        stubMessages(message);

        service.add(List.of(10L));

        verify(chatFavoriteMapper).insertFiles(5L, List.of(33));
    }

    @Test
    void addChatRecordCopiesSnapshotFileLinks() {
        ChatMessageRes message = message();
        message.setMessageType(MessageTypeEnum.CHAT_RECORD.getType());
        message.setData("{\"messages\":[]}");
        stubMessages(message);
        when(chatMessageMapper.selectRecordFilesByMessageIds(any()))
                .thenReturn(List.of(recordFile(10L, 7), recordFile(10L, 8)));

        service.add(List.of(10L));

        verify(chatFavoriteMapper).insertFiles(5L, List.of(7, 8));
    }

    // 多条聊天记录一次批量查文件关联，再按收藏批量插入
    @Test
    void addMultipleChatRecordsBatchesFileLookup() {
        ChatMessageRes first = message();
        first.setMessageType(MessageTypeEnum.CHAT_RECORD.getType());
        ChatMessageRes second = message();
        second.setMessageId(11L);
        second.setMessageType(MessageTypeEnum.CHAT_RECORD.getType());
        stubMessages(first, second);
        when(chatMessageMapper.selectRecordFilesByMessageIds(any()))
                .thenReturn(List.of(recordFile(10L, 7), recordFile(11L, 9)));

        service.add(List.of(10L, 11L));

        verify(chatMessageMapper, times(1)).selectRecordFilesByMessageIds(any());
        verify(chatFavoriteMapper).insertFiles(5L, List.of(7));
        verify(chatFavoriteMapper).insertFiles(5L, List.of(9));
    }

    @Test
    void addRejectsUnsupportedMessageType() {
        ChatMessageRes message = message();
        message.setMessageType(MessageTypeEnum.VIDEO_CALL.getType());
        stubMessages(message);

        assertThatThrownBy(() -> service.add(List.of(10L)))
                .isInstanceOf(AppException.class)
                .hasMessage("该类型消息不能收藏");
        verify(chatFavoriteMapper, never()).insert(any(ChatFavorite.class));
    }

    @Test
    void addRejectsRecalledMessage() {
        ChatMessageRes message = message();
        message.setStatus(MessageStatusEnum.RECALLED.getStatus());
        stubMessages(message);

        assertThatThrownBy(() -> service.add(List.of(10L)))
                .isInstanceOf(AppException.class)
                .hasMessage("消息状态异常");
    }

    // 无权访问的他人消息先按不存在处理，不能通过错误文案泄露状态或类型
    @Test
    void addRejectsOtherUsersCallMessageAsMissing() {
        ChatMessageRes message = message();
        message.setMessageType(MessageTypeEnum.VIDEO_CALL.getType());
        stubMessages(message);
        when(chatSessionUserMapper.selectList(any())).thenReturn(List.of());

        assertThatThrownBy(() -> service.add(List.of(10L)))
                .isInstanceOf(AppException.class)
                .hasMessage("消息不存在");
    }

    @Test
    void addRejectsOtherUsersRecalledMessageAsMissing() {
        ChatMessageRes message = message();
        message.setStatus(MessageStatusEnum.RECALLED.getStatus());
        stubMessages(message);
        when(chatSessionUserMapper.selectList(any())).thenReturn(List.of());

        assertThatThrownBy(() -> service.add(List.of(10L)))
                .isInstanceOf(AppException.class)
                .hasMessage("消息不存在");
    }

    @Test
    void addRejectsMissingMessage() {
        assertThatThrownBy(() -> service.add(List.of(10L)))
                .isInstanceOf(AppException.class)
                .hasMessage("消息不存在");
        verify(chatFavoriteMapper, never()).insert(any(ChatFavorite.class));
    }

    @Test
    void addRejectsInvalidMessageId() {
        assertThatThrownBy(() -> service.add(List.of(0L)))
                .isInstanceOf(AppException.class)
                .hasMessage("消息不存在");
    }

    @Test
    void addRejectsClearedMessage() {
        stubMessages(message());
        when(chatSessionUserMapper.selectList(any())).thenReturn(List.of(sessionUser(2000L)));

        assertThatThrownBy(() -> service.add(List.of(10L)))
                .isInstanceOf(AppException.class)
                .hasMessage("消息不存在");
    }

    @Test
    void addRejectsMessageFromOtherSession() {
        stubMessages(message());
        when(chatSessionUserMapper.selectList(any())).thenReturn(List.of());

        assertThatThrownBy(() -> service.add(List.of(10L)))
                .isInstanceOf(AppException.class)
                .hasMessage("消息不存在");
    }

    @Test
    void addRejectsGroupMessageBeforeJoin() {
        ChatMessageRes message = message();
        message.setContactId("G1");
        message.setContactType(1);
        UserContact group = new UserContact();
        group.setContactId("G1");
        group.setCreateTime(2000L);
        stubMessages(message);
        when(userContactMapper.selectList(any())).thenReturn(List.of(group));

        assertThatThrownBy(() -> service.add(List.of(10L)))
                .isInstanceOf(AppException.class)
                .hasMessage("消息不存在");
    }

    @Test
    void addGroupMessageAfterJoinAccepted() {
        ChatMessageRes message = message();
        message.setContactId("G1");
        message.setContactType(1);
        UserContact group = new UserContact();
        group.setContactId("G1");
        group.setCreateTime(500L);
        stubMessages(message);
        when(userContactMapper.selectList(any())).thenReturn(List.of(group));

        service.add(List.of(10L));

        verify(chatFavoriteMapper).insert(any(ChatFavorite.class));
    }

    @Test
    void duplicateFavoriteKeepsOriginalSnapshot() {
        stubMessages(message());
        when(chatFavoriteMapper.selectMessageIdsByUser(eq("U1"), any())).thenReturn(List.of(10L));

        service.add(List.of(10L));

        verify(chatFavoriteMapper, never()).insert(any(ChatFavorite.class));
    }

    // 并发重复收藏由唯一键兜底：不抛异常，也不给失败的那条插文件关联
    @Test
    void concurrentDuplicateFavoriteSkipsFileLinks() {
        ChatMessageRes message = message();
        message.setMessageType(MessageTypeEnum.FILE.getType());
        message.setFileId(33);
        stubMessages(message);
        when(chatFavoriteMapper.insert(any(ChatFavorite.class)))
                .thenThrow(new DuplicateKeyException("dup"));

        service.add(List.of(10L));

        verify(chatFavoriteMapper, never()).insertFiles(any(), any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void listHidesContentOfRecalledFavorites() {
        ChatFavoriteRes valid = new ChatFavoriteRes();
        valid.setId(1L);
        valid.setMessageContent("保留内容");
        valid.setInvalid(0);
        ChatFavoriteRes invalid = new ChatFavoriteRes();
        invalid.setId(2L);
        invalid.setMessageContent("原文");
        invalid.setData("{\"a\":1}");
        invalid.setFileId(9);
        invalid.setFileName("a.jpg");
        invalid.setFileType(0);
        invalid.setFileSize(100L);
        invalid.setInvalid(1);
        Page<ChatFavoriteRes> page = new Page<>(1, 20);
        page.setRecords(List.of(valid, invalid));
        page.setTotal(2);
        when(chatFavoriteMapper.selectFavoritePage(any(), eq("U1"))).thenReturn(page);

        PageRes<ChatFavoriteRes> res = service.list(1, 20);

        assertThat(res.getList()).hasSize(2);
        ChatFavoriteRes kept = res.getList().get(0);
        assertThat(kept.getMessageContent()).isEqualTo("保留内容");
        ChatFavoriteRes hidden = res.getList().get(1);
        assertThat(hidden.getMessageContent()).isEmpty();
        assertThat(hidden.getData()).isNull();
        assertThat(hidden.getFileId()).isNull();
        assertThat(hidden.getFileName()).isNull();
        assertThat(hidden.getFileType()).isNull();
        assertThat(hidden.getFileSize()).isNull();
        assertThat(hidden.getInvalid()).isEqualTo(1);
    }

    @Test
    void removeDeletesOwnFavoriteAndFileLinks() {
        when(chatFavoriteMapper.deleteByIdAndUser(5L, "U1")).thenReturn(1);

        service.remove(5L);

        verify(chatFavoriteMapper).deleteFilesByFavoriteId(5L);
    }

    @Test
    void removeIgnoresOtherUsersFavorite() {
        when(chatFavoriteMapper.deleteByIdAndUser(5L, "U1")).thenReturn(0);

        service.remove(5L);

        verify(chatFavoriteMapper, never()).deleteFilesByFavoriteId(any());
    }
}
