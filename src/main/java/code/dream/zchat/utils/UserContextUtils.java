package code.dream.zchat.utils;

import code.dream.zchat.entity.po.User;

/**
 * 用户上下文工具类
 */
public class UserContextUtils {
    private static final ThreadLocal<User> userThreadLocal = new ThreadLocal<>();

    public static User getUser() {
        return userThreadLocal.get();
    }

    public static void setUser(User user) {
        userThreadLocal.set(user);
    }

    public static void removeUser() {
        userThreadLocal.remove();
    }
}
