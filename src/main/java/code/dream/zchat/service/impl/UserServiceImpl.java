package code.dream.zchat.service.impl;

import code.dream.zchat.config.AppConfigProperties;
import code.dream.zchat.entity.po.User;
import code.dream.zchat.entity.req.user.LoginReq;
import code.dream.zchat.entity.req.user.RegisterReq;
import code.dream.zchat.entity.req.user.UpdateAvatarReq;
import code.dream.zchat.entity.req.user.UpdateUserInfoReq;
import code.dream.zchat.entity.res.user.LoginRes;
import code.dream.zchat.exception.AppException;
import code.dream.zchat.mapper.UserMapper;
import code.dream.zchat.service.IUserContactService;
import code.dream.zchat.service.IUserService;
import code.dream.zchat.utils.FileTools;
import code.dream.zchat.utils.RedisUtils;
import code.dream.zchat.utils.StringTools;
import code.dream.zchat.utils.UserContextUtils;
import code.dream.zchat.websocket.utils.ChannelContextUtils;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.util.UUID;

import static code.dream.zchat.constants.Constants.AVATAR_FOLDER;
import static code.dream.zchat.constants.Constants.LOGIN_LOCK_KEY;

/**
 * <p>
 * 用户表 服务实现类
 * </p>
 *
 * @author dream
 * @since 2026-01-06
 */
@Service
@RequiredArgsConstructor
public class UserServiceImpl extends ServiceImpl<UserMapper, User> implements IUserService {
    private static final String DUMMY_PASSWORD_HASH =
            cn.hutool.crypto.digest.BCrypt.hashpw("zchat-dummy-password");

    private final RedisUtils redisUtils;
    private final AppConfigProperties appConfigProperties;
    private final IUserContactService userContactService;
    private final ChannelContextUtils channelContextUtils;

    @Override
    @Transactional
    public void register(RegisterReq registerReq) {
        // 检查邮箱是否已经使用
        String email = registerReq.getEmail();
        LambdaQueryWrapper<User> queryWrapper = new LambdaQueryWrapper<>();
        queryWrapper.eq(User::getEmail, email);
        // 邮箱已使用
        if (exists(queryWrapper)) {
            throw new AppException("邮箱已使用");
        }
        String nickname = registerReq.getNickname();
        LambdaQueryWrapper<User> queryWrapper1 = new LambdaQueryWrapper<>();
        queryWrapper1.eq(User::getNickname, nickname);
        if (exists(queryWrapper1)) {
            throw new AppException("昵称已存在");
        }
        User user = new User();
        user.setEmail(email);
        user.setNickname(nickname);
        user.setPassword(cn.hutool.crypto.digest.BCrypt.hashpw(registerReq.getPassword()));
        user.setCreateTime(System.currentTimeMillis());
        // 随机ID可能碰撞，撞主键时重试
        boolean saved = false;
        for (int attempt = 0; attempt < 3 && !saved; attempt++) {
            user.setUserId(StringTools.getUserId());
            try {
                save(user);
                saved = true;
            } catch (org.springframework.dao.DuplicateKeyException e) {
                // 区分业务唯一键冲突（并发注册同邮箱/昵称）和 userId 主键碰撞
                String cause = String.valueOf(e.getMostSpecificCause().getMessage());
                if (cause.contains("user.email")) {
                    throw new AppException("邮箱已使用");
                }
                if (cause.contains("user.nickname")) {
                    throw new AppException("昵称已存在");
                }
                if (attempt == 2) {
                    throw new AppException("注册失败，请重试");
                }
            }
        }
        // 添加机器人好友
        userContactService.addRobotContact(user.getUserId());
    }

    @Override
    public LoginRes login(LoginReq loginReq) {
        // 查询用户是否存在
        String email = loginReq.getEmail();
        LambdaQueryWrapper<User> queryWrapper = new LambdaQueryWrapper<>();
        queryWrapper.eq(User::getEmail, email);
        User user = getOne(queryWrapper);
        String rawPassword = loginReq.getPassword();
        if (user == null) {
            // 与密码错误使用同一文案，避免枚举已注册邮箱
            // 同时做一次等价耗时的 BCrypt 校验，避免通过响应时间枚举邮箱
            cn.hutool.crypto.digest.BCrypt.checkpw(rawPassword, DUMMY_PASSWORD_HASH);
            throw new AppException("邮箱或密码错误");
        }
        // 密码错误（兼容历史 MD5 密码，登录成功后升级为 BCrypt）
        String storedPassword = user.getPassword();
        if (storedPassword != null && storedPassword.startsWith("$2")) {
            if (!cn.hutool.crypto.digest.BCrypt.checkpw(rawPassword, storedPassword)) {
                throw new AppException("邮箱或密码错误");
            }
        } else {
            if (!StringTools.md5(rawPassword).equals(storedPassword)) {
                throw new AppException("邮箱或密码错误");
            }
            LambdaUpdateWrapper<User> upgradeWrapper = new LambdaUpdateWrapper<>();
            upgradeWrapper.set(User::getPassword, cn.hutool.crypto.digest.BCrypt.hashpw(rawPassword));
            upgradeWrapper.eq(User::getUserId, user.getUserId());
            update(upgradeWrapper);
        }
        // 查询redis中的心跳信息，判断是否已经在别处登录
        String heartbeat = redisUtils.getHeartbeat(user.getUserId());
        if (heartbeat != null) {
            throw new AppException("该账号已在别处登录");
        }
        // 先确定本次 token，再用它作为锁值：旧退出请求只能删除自己那次登录留下的锁
        String token = UUID.randomUUID().toString();
        // 并发登录保护：同一账号短时间只允许一个登录请求继续（防止产生多个都有效的token）
        if (!redisUtils.trySet(LOGIN_LOCK_KEY + user.getUserId(), token, 5)) {
            throw new AppException("该账号已在别处登录");
        }
        // 删除上一次登录的token，并关闭旧设备残留的 WebSocket 连接
        redisUtils.removeUserToken(user.getUserId());
        channelContextUtils.kickOldChannel(user.getUserId());
        redisUtils.refreshToken(user, token);
        redisUtils.removeLoginLockIfValue(user.getUserId(), token);
        LoginRes loginRes = new LoginRes();
        loginRes.setToken(token);
        return loginRes;
    }

    @Override
    public void updateAvatar(UpdateAvatarReq updateAvatarReq) {
        // 新头像
        MultipartFile avatar = updateAvatarReq.getAvatar();
        String userId = UserContextUtils.getUser().getUserId();
        // 保存头像到本地
        FileTools.saveAvatar(avatar, userId, appConfigProperties.getFileFolder() + "/" + AVATAR_FOLDER);
        channelContextUtils.broadcastProfileUpdate(userId);
    }

    @Override
    public User updateInfo(UpdateUserInfoReq updateUserInfoReq) {
        String userId = UserContextUtils.getUser().getUserId();
        Integer gender = updateUserInfoReq.getGender();
        String personDesc = updateUserInfoReq.getPersonDesc();
        Integer joinType = updateUserInfoReq.getJoinType();
        if (gender == null && personDesc == null && joinType == null) {
            throw new AppException("没有需要更新的内容");
        }
        // 校验性别
        if (gender != null && gender != 0 && gender != 1) {
            throw new AppException("性别无效");
        }
        // 校验添加类型
        if (joinType != null && joinType != 0 && joinType != 1) {
            throw new AppException("添加类型无效");
        }
        // 校验个性签名长度
        if (personDesc != null && personDesc.codePointCount(0, personDesc.length()) > 200) {
            throw new AppException("个性签名不能超过200字");
        }
        LambdaUpdateWrapper<User> updateWrapper = new LambdaUpdateWrapper<>();
        // 性别非空才更新
        if (gender != null) {
            updateWrapper.set(User::getGender, gender);
        }
        // 添加类型非空才更新
        if (joinType != null) {
            updateWrapper.set(User::getJoinType, joinType);
        }
        // 个性签名只要传了就更新(空字符串表示清空签名)
        if (personDesc != null) {
            updateWrapper.set(User::getPersonDesc, personDesc);
        }
        updateWrapper.eq(User::getUserId, userId);
        update(updateWrapper);
        // 返回最新用户信息
        return getById(userId);
    }
}
