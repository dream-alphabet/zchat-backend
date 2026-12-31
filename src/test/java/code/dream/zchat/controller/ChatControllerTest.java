package code.dream.zchat.controller;

import code.dream.zchat.entity.po.User;
import code.dream.zchat.entity.req.chat.SendMsgReq;
import code.dream.zchat.entity.req.chat.ShareMsgReq;
import code.dream.zchat.entity.res.chat.ChatMessageRes;
import code.dream.zchat.exception.AppException;
import code.dream.zchat.service.IChatMessageService;
import code.dream.zchat.service.IChatSessionService;
import code.dream.zchat.utils.RedisUtils;
import code.dream.zchat.utils.UserContextUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ChatControllerTest {

    @Mock
    IChatSessionService chatSessionService;
    @Mock
    IChatMessageService chatMessageService;
    @Mock
    RedisUtils redisUtils;

    ChatController controller;

    @BeforeEach
    void setUp() {
        controller = new ChatController(chatSessionService, chatMessageService, redisUtils);
        User user = new User();
        user.setUserId("U1");
        UserContextUtils.setUser(user);
    }

    @AfterEach
    void tearDown() {
        UserContextUtils.removeUser();
    }

    // 发送校验失败时退回发送配额，但不可退还的请求次数闸门照常计数
    @Test
    void sendFailureRefundsRateLimitQuota() {
        SendMsgReq req = new SendMsgReq();
        req.setContactId("U2");
        req.setContactType(0);
        req.setMessageType(0);
        req.setMessageContent("hi");
        when(redisUtils.tryInc(anyString(), anyInt(), anyLong())).thenReturn(true);
        when(chatSessionService.sendMessage(req, "U1")).thenThrow(new AppException("消息内容不能超过2000字"));

        assertThatThrownBy(() -> controller.send(req))
                .isInstanceOf(AppException.class)
                .hasMessage("消息内容不能超过2000字");
        ArgumentCaptor<String> keys = ArgumentCaptor.forClass(String.class);
        verify(redisUtils, times(2)).tryInc(keys.capture(), anyInt(), anyLong());
        assertThat(keys.getAllValues().get(0)).isEqualTo("rate:chat:attempt:U1");
        assertThat(keys.getAllValues().get(1)).startsWith("rate:chat:send:U1:");
        verify(redisUtils).decr(keys.getAllValues().get(1));
    }

    // 请求次数闸门不可退还：超过上限后直接拒绝，不进入业务也不扣发送配额
    @Test
    void attemptGateRejectsBeforeServiceOrSendQuota() {
        SendMsgReq req = new SendMsgReq();
        req.setContactId("U2");
        req.setContactType(0);
        req.setMessageType(0);
        req.setMessageContent("hi");
        when(redisUtils.tryInc("rate:chat:attempt:U1", 120, 60)).thenReturn(false);

        assertThatThrownBy(() -> controller.send(req))
                .isInstanceOf(AppException.class)
                .hasMessage("发送过于频繁，请稍后再试");
        verify(redisUtils, times(1)).tryInc(anyString(), anyInt(), anyLong());
        verify(redisUtils, never()).decr(anyString());
        verifyNoInteractions(chatSessionService, chatMessageService);
    }

    // 转发校验失败时同样退回限流额度
    @Test
    void shareFailureRefundsRateLimitQuota() {
        ShareMsgReq req = new ShareMsgReq();
        req.setMessageId(1L);
        req.setContactId("U2");
        req.setContactType(0);
        when(redisUtils.tryInc(anyString(), anyInt(), anyLong())).thenReturn(true);
        when(chatMessageService.share(req)).thenThrow(new AppException("消息不存在"));

        assertThatThrownBy(() -> controller.share(req))
                .isInstanceOf(AppException.class)
                .hasMessage("消息不存在");
        ArgumentCaptor<String> keys = ArgumentCaptor.forClass(String.class);
        verify(redisUtils, times(2)).tryInc(keys.capture(), anyInt(), anyLong());
        assertThat(keys.getAllValues().get(0)).isEqualTo("rate:chat:attempt:U1");
        assertThat(keys.getAllValues().get(1)).startsWith("rate:chat:send:U1:");
        verify(redisUtils).decr(keys.getAllValues().get(1));
    }
}
