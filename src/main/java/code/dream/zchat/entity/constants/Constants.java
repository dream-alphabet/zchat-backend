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
    // 图形验证码redis key前缀
    public static final String CAPTCHA_KEY = "captcha:";
    // 图形验证码过期时间(3分钟)
    public static final long CAPTCHA_EXPIRE_TIME = 3 * 60;
    // token请求头名称
    public static final String TOKEN_HEADER = "token";
    // ws心跳的redis key前缀
    public static final String HEARTBEAT_KEY = "ws:heartbeat:";
    // 心跳过期时间(6秒)
    public static final long HEARTBEAT_EXPIRE_TIME = 6;
}
