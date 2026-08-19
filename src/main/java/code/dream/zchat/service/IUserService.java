package code.dream.zchat.service;

import code.dream.zchat.entity.po.User;
import code.dream.zchat.entity.req.user.LoginReq;
import code.dream.zchat.entity.req.user.RegisterReq;
import code.dream.zchat.entity.req.user.UpdateAvatarReq;
import code.dream.zchat.entity.req.user.UpdateUserInfoReq;
import code.dream.zchat.entity.res.user.LoginRes;
import com.baomidou.mybatisplus.extension.service.IService;

/**
 * <p>
 * 用户表 服务类
 * </p>
 *
 * @author dream
 * @since 2026-01-06
 */
public interface IUserService extends IService<User> {
    void register(RegisterReq registerReq);

    LoginRes login(LoginReq loginReq);

    void updateAvatar(UpdateAvatarReq updateAvatarReq);

    User updateInfo(UpdateUserInfoReq updateUserInfoReq);
}
