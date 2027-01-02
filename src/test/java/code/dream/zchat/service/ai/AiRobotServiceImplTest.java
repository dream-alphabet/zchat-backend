package code.dream.zchat.service.ai;

import code.dream.zchat.config.AiRobotProperties;
import code.dream.zchat.config.AppConfigProperties;
import code.dream.zchat.entity.enums.FileTypeEnum;
import code.dream.zchat.entity.enums.MessageTypeEnum;
import code.dream.zchat.entity.enums.UserContactTypeEnum;
import code.dream.zchat.entity.po.ChatFile;
import code.dream.zchat.entity.req.chat.SendMsgReq;
import code.dream.zchat.mapper.ChatFileMapper;
import code.dream.zchat.service.IChatSessionService;
import code.dream.zchat.utils.RedisUtils;
import code.dream.zchat.websocket.utils.ChannelContextUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.UserMessage;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Consumer;

import static code.dream.zchat.constants.Constants.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AiRobotServiceImplTest {

    @Mock
    ChatClient chatClient;
    @Mock
    ChatClient.ChatClientRequestSpec requestSpec;
    @Mock
    ChatClient.CallResponseSpec callResponseSpec;
    @Mock
    IChatSessionService chatSessionService;
    @Mock
    RedisUtils redisUtils;
    @Mock
    ChannelContextUtils channelContextUtils;
    @Mock
    ChatFileMapper chatFileMapper;
    @Mock
    AppConfigProperties appConfigProperties;

    AiRobotProperties aiRobotProperties = new AiRobotProperties();
    AiRobotServiceImpl aiRobotService;

    @TempDir
    Path tempDir;

    @BeforeEach
    void setUp() {
        aiRobotService = new AiRobotServiceImpl(chatClient, chatSessionService, redisUtils,
                channelContextUtils, chatFileMapper, appConfigProperties, aiRobotProperties,
                command -> command.run());
        // lenient: 非文本/图片消息不消耗限流配额, 不调用tryInc, 此stub仅对走限流分支的用例生效
        lenient().when(redisUtils.tryInc(anyString(), anyInt(), anyLong())).thenReturn(true);
        lenient().when(redisUtils.trySet(anyString(), anyString(), anyLong())).thenReturn(true);
        // lenient: 限流/不支持类型等路径不会调用prompt链, 这些stub仅在调用ai的用例中生效
        lenient().when(chatClient.prompt()).thenReturn(requestSpec);
        lenient().when(requestSpec.messages(any(UserMessage.class))).thenReturn(requestSpec);
        lenient().when(requestSpec.advisors(any(Consumer.class))).thenReturn(requestSpec);
        lenient().when(requestSpec.call()).thenReturn(callResponseSpec);
    }

    // 文本消息触发ai并发送回复
    @Test
    void textMessageTriggersAiAndSendsReply() {
        when(callResponseSpec.content()).thenReturn("你好，我是机器人");

        aiRobotService.triggerReply("session1", "user1", MessageTypeEnum.TEXT.getType(),
                null, "你好", null, null);

        ArgumentCaptor<SendMsgReq> captor = ArgumentCaptor.forClass(SendMsgReq.class);
        verify(chatSessionService).sendMessage(captor.capture(), eq(ROBOT_USER_ID));
        SendMsgReq req = captor.getValue();
        assertThat(req.getContactId()).isEqualTo("user1");
        assertThat(req.getContactType()).isEqualTo(UserContactTypeEnum.USER.getType());
        assertThat(req.getMessageType()).isEqualTo(MessageTypeEnum.TEXT.getType());
        assertThat(req.getMessageContent()).isEqualTo("你好，我是机器人");
        verify(channelContextUtils).sendAiTyping("user1", "session1");
        verify(redisUtils).tryInc(AI_RATE_LIMIT_KEY + "user1", 10, 60);
    }

    @Test
    void textReplyAcquiresAndReleasesDistributedLock() {
        when(callResponseSpec.content()).thenReturn("ok");

        aiRobotService.triggerReply("session1", "user1", MessageTypeEnum.TEXT.getType(),
                null, "你好", null, null);

        verify(redisUtils).trySet(startsWith(AI_REPLY_LOCK_KEY + "user1"), anyString(), eq(300L));
        verify(redisUtils).removeKeyIfValueMatches(startsWith(AI_REPLY_LOCK_KEY + "user1"), anyString());
    }

    // 图片消息触发多模态调用(带media)
    @Test
    void imageMessageTriggersMultimodalCall() throws IOException {
        when(callResponseSpec.content()).thenReturn("图里是一只猫");
        // 准备图片文件: {tempDir}/messages/1.png
        Path dir = Files.createDirectories(tempDir.resolve("messages"));
        Files.write(dir.resolve("1.png"), new byte[]{(byte) 0x89, 'P', 'N', 'G'});
        when(appConfigProperties.getFileFolder()).thenReturn(tempDir.toString());
        ChatFile chatFile = new ChatFile();
        chatFile.setId(1);
        when(chatFileMapper.selectById(1)).thenReturn(chatFile);

        aiRobotService.triggerReply("session1", "user1", MessageTypeEnum.FILE.getType(),
                FileTypeEnum.IMAGE.getType(), "看看这张图", "1.png", 1);

        // 捕获传给chatClient的用户消息, 断言包含media
        ArgumentCaptor<UserMessage> userCaptor = ArgumentCaptor.forClass(UserMessage.class);
        verify(requestSpec).messages(userCaptor.capture());
        assertThat(userCaptor.getValue().getMedia()).hasSize(1);
        assertThat(userCaptor.getValue().getMedia().get(0).getMimeType().getSubtype()).isEqualTo("png");
        // 占位文本替换为描述文本, 避免会话记忆里留下无意义内容
        assertThat(userCaptor.getValue().getText()).isEqualTo("用户发送了一张图片(1.png)");
        // 回复正常发送
        ArgumentCaptor<SendMsgReq> captor = ArgumentCaptor.forClass(SendMsgReq.class);
        verify(chatSessionService).sendMessage(captor.capture(), eq(ROBOT_USER_ID));
        assertThat(captor.getValue().getMessageContent()).isEqualTo("图里是一只猫");
    }

    // 大写扩展名图片在 Linux 上按原始文件名读取，不能因为转小写找不到文件
    @Test
    void uppercaseImageExtensionReadsMedia() throws IOException {
        when(callResponseSpec.content()).thenReturn("图里是一只猫");
        Path dir = Files.createDirectories(tempDir.resolve("messages"));
        Files.write(dir.resolve("2.JPG"), new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF});
        when(appConfigProperties.getFileFolder()).thenReturn(tempDir.toString());
        ChatFile chatFile = new ChatFile();
        chatFile.setId(2);
        when(chatFileMapper.selectById(2)).thenReturn(chatFile);

        aiRobotService.triggerReply("session1", "user1", MessageTypeEnum.FILE.getType(),
                FileTypeEnum.IMAGE.getType(), "看看这张图", "2.JPG", 2);

        ArgumentCaptor<UserMessage> userCaptor = ArgumentCaptor.forClass(UserMessage.class);
        verify(requestSpec).messages(userCaptor.capture());
        assertThat(userCaptor.getValue().getMedia()).hasSize(1);
        assertThat(userCaptor.getValue().getMedia().get(0).getMimeType().getSubtype()).isEqualTo("jpeg");
    }

    // 非文本/图片消息不调ai, 回复提示文案
    @Test
    void unsupportedMessageTypeRepliesNotice() {
        aiRobotService.triggerReply("session1", "user1", MessageTypeEnum.VOICE.getType(),
                null, null, "voice.m4a", 5);

        ArgumentCaptor<SendMsgReq> captor = ArgumentCaptor.forClass(SendMsgReq.class);
        verify(chatSessionService).sendMessage(captor.capture(), eq(ROBOT_USER_ID));
        assertThat(captor.getValue().getMessageContent()).isEqualTo(ROBOT_AI_NOT_SUPPORTED_REPLY);
        verify(chatClient, never()).prompt();
        verify(channelContextUtils, never()).sendAiTyping(anyString(), anyString());
    }

    // 限流时每个窗口只发送一次限流文案且不调ai
    @Test
    void rateLimitedSendsLimitReply() {
        when(redisUtils.tryInc(eq(AI_RATE_LIMIT_KEY + "user1"), anyInt(), anyLong())).thenReturn(false);
        when(redisUtils.tryInc(eq(AI_RATE_LIMIT_KEY + "user1:notice"), anyInt(), anyLong())).thenReturn(true);

        aiRobotService.triggerReply("session1", "user1", MessageTypeEnum.TEXT.getType(),
                null, "你好", null, null);

        ArgumentCaptor<SendMsgReq> captor = ArgumentCaptor.forClass(SendMsgReq.class);
        verify(chatSessionService).sendMessage(captor.capture(), eq(ROBOT_USER_ID));
        assertThat(captor.getValue().getMessageContent()).isEqualTo(ROBOT_AI_LIMIT_REPLY);
        verify(chatClient, never()).prompt();
        verify(channelContextUtils, never()).sendAiTyping(anyString(), anyString());
    }

    // ai异常时发送兜底文案并回退已消耗配额
    @Test
    void aiErrorSendsFallbackReply() {
        when(callResponseSpec.content()).thenThrow(new RuntimeException("api error"));

        aiRobotService.triggerReply("session1", "user1", MessageTypeEnum.TEXT.getType(),
                null, "你好", null, null);

        ArgumentCaptor<SendMsgReq> captor = ArgumentCaptor.forClass(SendMsgReq.class);
        verify(chatSessionService).sendMessage(captor.capture(), eq(ROBOT_USER_ID));
        assertThat(captor.getValue().getMessageContent()).isEqualTo(ROBOT_AI_BUSY_REPLY);
        verify(redisUtils, times(1)).decr(AI_RATE_LIMIT_KEY + "user1");
    }

    // 非支持类型提示发送失败时未消耗配额，不能误减限流计数
    @Test
    void unsupportedReplyFailureDoesNotDecrQuota() {
        doAnswer(inv -> {
            SendMsgReq req = inv.getArgument(0);
            if (ROBOT_AI_NOT_SUPPORTED_REPLY.equals(req.getMessageContent())) {
                throw new RuntimeException("db error");
            }
            return null;
        }).when(chatSessionService).sendMessage(any(SendMsgReq.class), eq(ROBOT_USER_ID));

        aiRobotService.triggerReply("session1", "user1", MessageTypeEnum.VOICE.getType(),
                null, null, "voice.m4a", 5);

        verify(redisUtils, never()).decr(anyString());
        ArgumentCaptor<SendMsgReq> captor = ArgumentCaptor.forClass(SendMsgReq.class);
        verify(chatSessionService, times(2)).sendMessage(captor.capture(), eq(ROBOT_USER_ID));
        assertThat(captor.getAllValues().get(1).getMessageContent()).isEqualTo(ROBOT_AI_BUSY_REPLY);
    }

    // 限流提示发送失败时不能把已满的配额减回来
    @Test
    void rateLimitReplyFailureDoesNotDecrQuota() {
        when(redisUtils.tryInc(eq(AI_RATE_LIMIT_KEY + "user1"), anyInt(), anyLong())).thenReturn(false);
        when(redisUtils.tryInc(eq(AI_RATE_LIMIT_KEY + "user1:notice"), anyInt(), anyLong())).thenReturn(true);
        doAnswer(inv -> {
            SendMsgReq req = inv.getArgument(0);
            if (ROBOT_AI_LIMIT_REPLY.equals(req.getMessageContent())) {
                throw new RuntimeException("db error");
            }
            return null;
        }).when(chatSessionService).sendMessage(any(SendMsgReq.class), eq(ROBOT_USER_ID));

        aiRobotService.triggerReply("session1", "user1", MessageTypeEnum.TEXT.getType(),
                null, "你好", null, null);

        verify(redisUtils, never()).decr(anyString());
    }

    @Test
    void rateLimitedNoticeSentAtMostOncePerWindow() {
        when(redisUtils.tryInc(eq(AI_RATE_LIMIT_KEY + "user1"), anyInt(), anyLong())).thenReturn(false);
        when(redisUtils.tryInc(eq(AI_RATE_LIMIT_KEY + "user1:notice"), anyInt(), anyLong())).thenReturn(false);

        aiRobotService.triggerReply("session1", "user1", MessageTypeEnum.TEXT.getType(),
                null, "你好", null, null);

        verifyNoInteractions(chatSessionService);
    }

    // ai返回空时发送兜底文案
    @Test
    void emptyAiResponseSendsFallbackReply() {
        when(callResponseSpec.content()).thenReturn("   ");

        aiRobotService.triggerReply("session1", "user1", MessageTypeEnum.TEXT.getType(),
                null, "你好", null, null);

        ArgumentCaptor<SendMsgReq> captor = ArgumentCaptor.forClass(SendMsgReq.class);
        verify(chatSessionService).sendMessage(captor.capture(), eq(ROBOT_USER_ID));
        assertThat(captor.getValue().getMessageContent()).isEqualTo(ROBOT_AI_BUSY_REPLY);
    }

    // 超长回复截断
    @Test
    void longAiResponseIsTruncated() {
        when(callResponseSpec.content()).thenReturn("a".repeat(ROBOT_AI_MAX_LENGTH + 100));

        aiRobotService.triggerReply("session1", "user1", MessageTypeEnum.TEXT.getType(),
                null, "你好", null, null);

        ArgumentCaptor<SendMsgReq> captor = ArgumentCaptor.forClass(SendMsgReq.class);
        verify(chatSessionService).sendMessage(captor.capture(), eq(ROBOT_USER_ID));
        assertThat(captor.getValue().getMessageContent()).hasSize(ROBOT_AI_MAX_LENGTH);
    }

    // 截断位置落在 emoji 上时按 code point 截断，不产生孤立代理
    @Test
    void longAiResponseWithEmojiIsTruncatedSafely() {
        String reply = "a".repeat(ROBOT_AI_MAX_LENGTH - 1) + "😀😀😀";
        when(callResponseSpec.content()).thenReturn(reply);

        aiRobotService.triggerReply("session1", "user1", MessageTypeEnum.TEXT.getType(),
                null, "你好", null, null);

        ArgumentCaptor<SendMsgReq> captor = ArgumentCaptor.forClass(SendMsgReq.class);
        verify(chatSessionService).sendMessage(captor.capture(), eq(ROBOT_USER_ID));
        String content = captor.getValue().getMessageContent();
        assertThat(content.codePointCount(0, content.length())).isEqualTo(ROBOT_AI_MAX_LENGTH);
        assertThat(content).isEqualTo("a".repeat(ROBOT_AI_MAX_LENGTH - 1) + "😀");
    }

    // 图片文件不存在时降级为纯文本
    @Test
    void missingImageDegradesToTextOnly() {
        when(callResponseSpec.content()).thenReturn("好的");
        // lenient: 文件记录不存在时loadImageMedia提前返回, 不会读取fileFolder
        lenient().when(appConfigProperties.getFileFolder()).thenReturn(tempDir.toString());
        when(chatFileMapper.selectById(1)).thenReturn(null);

        aiRobotService.triggerReply("session1", "user1", MessageTypeEnum.FILE.getType(),
                FileTypeEnum.IMAGE.getType(), "看看这张图", "1.png", 1);

        ArgumentCaptor<UserMessage> userCaptor = ArgumentCaptor.forClass(UserMessage.class);
        verify(requestSpec).messages(userCaptor.capture());
        assertThat(userCaptor.getValue().getMedia()).isEmpty();
    }

    // 线程池队列满时异步回复机器人繁忙
    @Test
    void rejectedTaskSendsBusyReply() {
        AiRobotServiceImpl rejectedService = new AiRobotServiceImpl(chatClient, chatSessionService, redisUtils,
                channelContextUtils, chatFileMapper, appConfigProperties, aiRobotProperties,
                command -> {
                    throw new java.util.concurrent.RejectedExecutionException("full");
                });

        rejectedService.triggerReply("session1", "user1", MessageTypeEnum.TEXT.getType(),
                null, "你好", null, null);

        ArgumentCaptor<SendMsgReq> captor = ArgumentCaptor.forClass(SendMsgReq.class);
        verify(chatSessionService, timeout(5000)).sendMessage(captor.capture(), eq(ROBOT_USER_ID));
        assertThat(captor.getValue().getMessageContent()).isEqualTo(ROBOT_AI_BUSY_REPLY);
    }

    // Spring ThreadPoolTaskExecutor 队列满时同样回复机器人繁忙
    @Test
    void taskRejectedExceptionSendsBusyReply() {
        AiRobotServiceImpl rejectedService = new AiRobotServiceImpl(chatClient, chatSessionService, redisUtils,
                channelContextUtils, chatFileMapper, appConfigProperties, aiRobotProperties,
                command -> {
                    throw new org.springframework.core.task.TaskRejectedException("full");
                });

        rejectedService.triggerReply("session1", "user1", MessageTypeEnum.TEXT.getType(),
                null, "你好", null, null);

        ArgumentCaptor<SendMsgReq> captor = ArgumentCaptor.forClass(SendMsgReq.class);
        verify(chatSessionService, timeout(5000)).sendMessage(captor.capture(), eq(ROBOT_USER_ID));
        assertThat(captor.getValue().getMessageContent()).isEqualTo(ROBOT_AI_BUSY_REPLY);
    }
}
