package code.dream.zchat.controller;

import code.dream.zchat.config.AppConfigProperties;
import code.dream.zchat.entity.po.User;
import code.dream.zchat.service.IUserService;
import code.dream.zchat.utils.RedisUtils;
import code.dream.zchat.utils.UserContextUtils;
import code.dream.zchat.websocket.utils.ChannelContextUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UserControllerLogoutTest {
    @Mock
    IUserService userService;
    @Mock
    RedisUtils redisUtils;
    @Mock
    ChannelContextUtils channelContextUtils;
    @Mock
    AppConfigProperties appConfigProperties;

    UserController controller;

    @BeforeEach
    void setUp() {
        controller = new UserController(userService, redisUtils, channelContextUtils, appConfigProperties);
        User user = new User();
        user.setUserId("U1");
        UserContextUtils.setUser(user);
    }

    @AfterEach
    void tearDown() {
        UserContextUtils.removeUser();
    }

    private MockHttpServletRequest request(String token) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("token", token);
        return request;
    }

    @Test
    void currentTokenLogoutRevokesSessionAndChannel() {
        when(redisUtils.removeUserTokenIfMatches("U1", "t1")).thenReturn(true);

        controller.logout(request("t1"));

        verify(redisUtils).removeLoginLockIfValue("U1", "t1");
        verify(channelContextUtils).logout("U1", "t1");
    }

    @Test
    void staleLogoutDoesNotEvictNewSession() {
        when(redisUtils.removeUserTokenIfMatches("U1", "old")).thenReturn(false);

        controller.logout(request("old"));

        verify(redisUtils, never()).removeLoginLockIfValue(anyString(), anyString());
        verify(channelContextUtils, never()).logout(anyString(), anyString());
    }
}
