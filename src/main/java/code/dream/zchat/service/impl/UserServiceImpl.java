package code.dream.zchat.service.impl;

import cn.hutool.json.JSONUtil;
import code.dream.zchat.entity.po.User;
import code.dream.zchat.entity.req.user.LoginReq;
import code.dream.zchat.entity.req.user.RegisterReq;
import code.dream.zchat.entity.res.user.LoginRes;
import code.dream.zchat.exception.AppException;
import code.dream.zchat.mapper.UserMapper;
import code.dream.zchat.service.IUserService;
import code.dream.zchat.utils.StringTools;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static code.dream.zchat.entity.constants.Constants.TOKEN_EXPIRE_TIME;
import static code.dream.zchat.entity.constants.Constants.TOKEN_REDIS_KEY;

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
    private final StringRedisTemplate redisTemplate;

    @Override
    public void register(RegisterReq registerReq) {
        // 检查邮箱是否已经使用
        String email = registerReq.getEmail();
        LambdaQueryWrapper<User> queryWrapper = new LambdaQueryWrapper<>();
        queryWrapper.eq(User::getEmail, email);
        // 邮箱已使用
        if (exists(queryWrapper)) {
            throw new AppException("邮箱已使用");
        }
        User user = new User();
        user.setUserId(StringTools.getUserId());
        user.setEmail(email);
        user.setNickname(registerReq.getNickname());
        user.setPassword(StringTools.md5(registerReq.getPassword()));
        user.setCreateTime(System.currentTimeMillis());
        save(user);
        // TODO 添加机器人好友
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
        // TODO 查询redis中的心跳信息，判断是否已经在别处登录
        // 生成token并存入redis
        String token = UUID.randomUUID().toString();
        redisTemplate.opsForValue().set(TOKEN_REDIS_KEY + token, JSONUtil.toJsonStr(user), TOKEN_EXPIRE_TIME, TimeUnit.SECONDS);
        LoginRes loginRes = new LoginRes();
        loginRes.setToken(token);
        return loginRes;
    }
}
