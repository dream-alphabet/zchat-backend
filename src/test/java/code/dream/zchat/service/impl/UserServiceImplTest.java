package code.dream.zchat.service.impl;

import cn.hutool.crypto.digest.BCrypt;
import code.dream.zchat.config.AppConfigProperties;
import code.dream.zchat.entity.po.User;
import code.dream.zchat.entity.req.user.LoginReq;
import code.dream.zchat.entity.req.user.RegisterReq;
import code.dream.zchat.entity.res.user.LoginRes;
import code.dream.zchat.exception.AppException;
import code.dream.zchat.mapper.UserMapper;
import code.dream.zchat.service.IUserContactService;
import code.dream.zchat.utils.RedisUtils;
import code.dream.zchat.websocket.utils.ChannelContextUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class UserServiceImplTest {

    @Mock
    UserMapper userMapper;
    @Mock
    RedisUtils redisUtils;
    @Mock
    AppConfigProperties appConfigProperties;
    @Mock
    IUserContactService userContactService;
    @Mock
    ChannelContextUtils channelContextUtils;

    UserServiceImpl service;

    @BeforeEach
    void setUp() {
        com.baomidou.mybatisplus.core.metadata.TableInfoHelper.initTableInfo(
                new org.apache.ibatis.builder.MapperBuilderAssistant(
                        new com.baomidou.mybatisplus.core.MybatisConfiguration(), ""),
                User.class);
        service = new UserServiceImpl(redisUtils, appConfigProperties, userContactService, channelContextUtils);
        ReflectionTestUtils.setField(service, "baseMapper", userMapper);
    }

    private RegisterReq registerReq() {
        RegisterReq req = new RegisterReq();
        req.setEmail("a@zchat.test");
        req.setNickname("nick");
        req.setPassword("12345678");
        return req;
    }

    // 并发注册同邮箱：应用层查重都通过，数据库唯一键兜底给出明确提示
    @Test
    void registerConcurrentEmailConflictRejected() {
        when(userMapper.exists(any())).thenReturn(false);
        when(userMapper.insert(any(User.class)))
                .thenThrow(new DuplicateKeyException("Duplicate entry 'a@zchat.test' for key 'user.email'"));

        assertThatThrownBy(() -> service.register(registerReq()))
                .isInstanceOf(AppException.class)
                .hasMessage("邮箱已使用");
        verify(userContactService, never()).addRobotContact(anyString());
    }

    // 并发注册同昵称
    @Test
    void registerConcurrentNicknameConflictRejected() {
        when(userMapper.exists(any())).thenReturn(false);
        when(userMapper.insert(any(User.class)))
                .thenThrow(new DuplicateKeyException("Duplicate entry 'nick' for key 'user.nickname'"));

        assertThatThrownBy(() -> service.register(registerReq()))
                .isInstanceOf(AppException.class)
                .hasMessage("昵称已存在");
    }

    // 用户不存在与密码错误返回同一文案，避免枚举邮箱
    @Test
    void loginUnknownEmailUsesSameError() {
        when(userMapper.selectOne(any(), anyBoolean())).thenReturn(null);
        LoginReq req = new LoginReq();
        req.setEmail("nobody@zchat.test");
        req.setPassword("wrongpass");

        assertThatThrownBy(() -> service.login(req))
                .isInstanceOf(AppException.class)
                .hasMessage("邮箱或密码错误");
    }

    // 密码错误不进入登录态
    @Test
    void loginWrongPasswordRejected() {
        User user = new User();
        user.setUserId("U1");
        user.setPassword(BCrypt.hashpw("rightpass"));
        when(userMapper.selectOne(any(), anyBoolean())).thenReturn(user);
        LoginReq req = new LoginReq();
        req.setEmail("a@zchat.test");
        req.setPassword("wrongpass");

        assertThatThrownBy(() -> service.login(req))
                .isInstanceOf(AppException.class)
                .hasMessage("邮箱或密码错误");
        verify(redisUtils, never()).refreshToken(any(), anyString());
    }

    // 已有心跳（已在别处登录）直接拒绝
    @Test
    void loginAlreadyOnlineRejected() {
        User user = new User();
        user.setUserId("U1");
        user.setPassword(BCrypt.hashpw("rightpass"));
        when(userMapper.selectOne(any(), anyBoolean())).thenReturn(user);
        when(redisUtils.getHeartbeat("U1")).thenReturn("192.168.1.2");
        LoginReq req = new LoginReq();
        req.setEmail("a@zchat.test");
        req.setPassword("rightpass");

        assertThatThrownBy(() -> service.login(req))
                .isInstanceOf(AppException.class)
                .hasMessage("该账号已在别处登录");
        verify(redisUtils, never()).trySet(anyString(), anyString(), anyLong());
    }

    // 并发登录拿不到锁时拒绝第二个请求
    @Test
    void loginLockNotAcquiredRejected() {
        User user = new User();
        user.setUserId("U1");
        user.setPassword(BCrypt.hashpw("rightpass"));
        when(userMapper.selectOne(any(), anyBoolean())).thenReturn(user);
        when(redisUtils.trySet(anyString(), anyString(), anyLong())).thenReturn(false);
        LoginReq req = new LoginReq();
        req.setEmail("a@zchat.test");
        req.setPassword("rightpass");

        assertThatThrownBy(() -> service.login(req))
                .isInstanceOf(AppException.class)
                .hasMessage("该账号已在别处登录");
        verify(redisUtils, never()).refreshToken(any(), anyString());
    }

    // 空更新请求直接拒绝，不能生成没有 SET 的 UPDATE
    @Test
    void updateInfoEmptyRequestRejected() {
        User loginUser = new User();
        loginUser.setUserId("U1");
        code.dream.zchat.utils.UserContextUtils.setUser(loginUser);
        try {
            code.dream.zchat.entity.req.user.UpdateUserInfoReq req =
                    new code.dream.zchat.entity.req.user.UpdateUserInfoReq();

            assertThatThrownBy(() -> service.updateInfo(req))
                    .isInstanceOf(AppException.class)
                    .hasMessage("没有需要更新的内容");
            verify(userMapper, never()).update(any(), any());
        } finally {
            code.dream.zchat.utils.UserContextUtils.removeUser();
        }
    }

    // 正常登录签发 token 并写入 redis
    @Test
    void loginSuccessIssuesToken() {
        User user = new User();
        user.setUserId("U1");
        user.setPassword(BCrypt.hashpw("rightpass"));
        when(userMapper.selectOne(any(), anyBoolean())).thenReturn(user);
        when(redisUtils.trySet(anyString(), anyString(), anyLong())).thenReturn(true);
        LoginReq req = new LoginReq();
        req.setEmail("a@zchat.test");
        req.setPassword("rightpass");

        LoginRes res = service.login(req);

        assertThat(res.getToken()).isNotBlank();
        verify(redisUtils).removeUserToken("U1");
        verify(channelContextUtils).kickOldChannel("U1");
        verify(redisUtils).refreshToken(user, res.getToken());
        verify(redisUtils).removeLoginLockIfValue("U1", res.getToken());
    }

    // 个性签名按 Unicode 字符计数，101 个 emoji 只有 101 字，不能被 UTF-16 长度误拒
    @Test
    void updateInfoCountsEmojiAsOneCharacter() {
        User loginUser = new User();
        loginUser.setUserId("U1");
        code.dream.zchat.utils.UserContextUtils.setUser(loginUser);
        try {
            code.dream.zchat.entity.req.user.UpdateUserInfoReq req =
                    new code.dream.zchat.entity.req.user.UpdateUserInfoReq();
            req.setPersonDesc("\uD83D\uDE00".repeat(101));
            when(userMapper.update(any(), any())).thenReturn(1);
            when(userMapper.selectById("U1")).thenReturn(loginUser);

            User res = service.updateInfo(req);

            assertThat(res).isSameAs(loginUser);
            verify(userMapper).update(any(), any());
        } finally {
            code.dream.zchat.utils.UserContextUtils.removeUser();
        }
    }
}
