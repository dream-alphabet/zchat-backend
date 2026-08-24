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
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.util.UUID;

import static code.dream.zchat.constants.Constants.AVATAR_FOLDER;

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
    private final RedisUtils redisUtils;
    private final AppConfigProperties appConfigProperties;
    private final IUserContactService userContactService;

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
        user.setUserId(StringTools.getUserId());
        user.setEmail(email);
        user.setNickname(nickname);
        user.setPassword(StringTools.md5(registerReq.getPassword()));
        user.setCreateTime(System.currentTimeMillis());
        save(user);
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
        if (user == null) {
            throw new AppException("用户不存在, 请先注册");
        }
        // 密码错误
        if (!StringTools.md5(loginReq.getPassword()).equals(user.getPassword())) {
            throw new AppException("邮箱或密码错误");
        }
        // 查询redis中的心跳信息，判断是否已经在别处登录
        String heartbeat = redisUtils.getHeartbeat(user.getUserId());
        if (heartbeat != null) {
            throw new AppException("该账号已在别处登录");
        }
        // 删除上一次登录的token
        redisUtils.removeUserToken(user.getUserId());
        // 生成token并存入redis
        String token = UUID.randomUUID().toString();
        redisUtils.refreshToken(user, token);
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
    }

    @Override
    public User updateInfo(UpdateUserInfoReq updateUserInfoReq) {
        String userId = UserContextUtils.getUser().getUserId();
        Integer gender = updateUserInfoReq.getGender();
        String personDesc = updateUserInfoReq.getPersonDesc();
        Integer joinType = updateUserInfoReq.getJoinType();
        // 校验性别
        if (gender != null && gender != 0 && gender != 1) {
            throw new AppException("性别无效");
        }
        // 校验添加类型
        if (joinType != null && joinType != 0 && joinType != 1) {
            throw new AppException("添加类型无效");
        }
        // 校验个性签名长度
        if (personDesc != null && personDesc.length() > 200) {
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
