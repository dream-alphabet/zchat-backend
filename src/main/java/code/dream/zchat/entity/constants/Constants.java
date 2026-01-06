package code.dream.zchat.entity.constants;

public class Constants {
    // 用户id长度
    public static final int USER_ID_LENGTH = 12;
    // 群聊id长度
    public static final int GROUP_ID_LENGTH = 12;
    // token的redis key前缀
    public static final String TOKEN_REDIS_KEY = "user:token:";
    // token过期时间(7天)
    public static final long TOKEN_EXPIRE_TIME = 60 * 60 * 24 * 7;
}
