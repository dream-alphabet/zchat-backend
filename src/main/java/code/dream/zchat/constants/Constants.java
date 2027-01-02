package code.dream.zchat.constants;

import java.util.List;

// 业务常量类
public class Constants {
    // 用户id长度
    public static final int USER_ID_LENGTH = 12;
    // 群聊id长度
    public static final int GROUP_ID_LENGTH = 12;
    // 用户持有的token的redis key前缀
    public static final String USER_TOKEN_KEY = "user_token:";
    // token的redis key前缀
    public static final String TOKEN_REDIS_KEY = "user:token:";
    // token过期时间(7天)
    public static final long TOKEN_EXPIRE_TIME = 60 * 60 * 24 * 7;
    // 图形验证码redis key前缀
    public static final String CAPTCHA_KEY = "captcha:";
    // 并发登录短锁key前缀
    public static final String LOGIN_LOCK_KEY = "login:lock:";
    // 图形验证码过期时间(3分钟)
    public static final long CAPTCHA_EXPIRE_TIME = 3 * 60;
    // token请求头名称
    public static final String TOKEN_HEADER = "token";
    // ws心跳的redis key前缀
    public static final String HEARTBEAT_KEY = "ws:heartbeat:";
    // 心跳过期时间(15秒)：客户端 5 秒一次心跳，留足弱网/GC 抖动余量
    public static final long HEARTBEAT_EXPIRE_TIME = 15;
    // 图片不能大于50MB
    public static final int IMAGE_MAX_MB = 50;
    public static final long IMAGE_MAX_SIZE = IMAGE_MAX_MB * 1000 * 1000L;
    // 视频不能大于100MB
    public static final int VIDEO_MAX_MB = 100;
    public static final long VIDEO_MAX_SIZE = VIDEO_MAX_MB * 1000 * 1000L;
    // 其余文件不能大于100MB
    public static final int FILE_MAX_MB = 100;
    public static final long FILE_MAX_SIZE = FILE_MAX_MB * 1000 * 1000L;
    // 支持的图片格式
    public static final List<String> SUPPORTED_IMAGE_FORMATS = List.of("jpg", "jpeg", "png", "gif", "webp", "bmp");
    // 支持的视频格式
    public static final List<String> SUPPORTED_VIDEO_FORMATS = List.of("mp4");
    // 头像/封面存放目录
    public static final String AVATAR_FOLDER = "avatar";
    // 消息文件存放目录
    public static final String MESSAGE_FOLDER = "messages";
    // 朋友圈文件存放目录
    public static final String MOMENTS_FOLDER = "moments";
    // 朋友圈背景存放目录
    public static final String MOMENTS_BACKGROUND_FOLDER = "moments_background";
    // 群文件存放目录
    public static final String GROUP_FILE_FOLDER = "group_files";
    // 群文件上传分片临时目录
    public static final String GROUP_UPLOAD_TEMP_FOLDER = "group_upload_temp";
    // 群文件分片大小（2MiB）
    public static final int GROUP_FILE_CHUNK_BYTES = 2 * 1024 * 1024;
    // 单个群的文件总容量上限（2GiB）
    public static final long GROUP_FILE_QUOTA_BYTES = 2L * 1024 * 1024 * 1024;
    // 群文件上传会话有效期（24小时，滑动续期）
    public static final long GROUP_FILE_UPLOAD_EXPIRE_MS = 24L * 60 * 60 * 1000;
    // 消息撤回时间限制(5分钟)
    public static final long RECALL_MESSAGE_LIMIT = 5 * 60 * 1000L;
    // 每个用户每分钟上传总流量上限（聊天文件与朋友圈共用同一 Redis 计数）
    public static final long UPLOAD_QUOTA_BYTES_PER_MINUTE = 300L * 1024 * 1024;
    public static final String UPLOAD_QUOTA_KEY_PREFIX = "quota:upload:minute:";
    public static final long UPLOAD_QUOTA_WINDOW_SECONDS = 60;
    // 请求开始时间key
    public static final String REQUEST_START_TIME_KEY = "request_start_time";
    // 请求错误码key
    public static final String REQUEST_ERROR_CODE_KEY = "request_error_code";
    // 音视频通话锁key
    public static final String RTC_LOCK = "rtc_lock:";
    // 音视频通话开始时间key
    public static final String RTC_START_TIME_KEY = "rtc_start_time:";
    // 机器人用户id(因为接口经常要校验联系人类型，所以加一个U)
    public static final String ROBOT_USER_ID = "URobot";
    // 机器人用户昵称
    public static final String ROBOT_NICKNAME = "zchat机器人";
    // 机器人打招呼消息
    public static final String ROBOT_GREETING = "欢迎来到zchat, 如果需要聊天或者帮忙可以找我";
    // 机器人个性签名
    public static final String ROBOT_PERSON_DESC = "我是一个乐于助人的机器人，希望我可以帮上你的忙";
    // 机器人限流key
    public static final String AI_RATE_LIMIT_KEY = "ai:rate:";
    // 机器人回复串行锁key（多实例共享）
    public static final String AI_REPLY_LOCK_KEY = "ai:reply:lock:";
    // 机器人ai系统提示
    public static final String ROBOT_AI_SYSTEM_PROMPT = "你是zchat的机器人助手，名字叫\"" + ROBOT_NICKNAME + "\"，"
            + ROBOT_PERSON_DESC + "。你乐于助人，用简洁的中文回答，不知道的事情直接说明不要编造，"
            + "尽量使用纯文本回答，除非必要不要使用markdown格式。";
    // 机器人ai失败兜底文案
    public static final String ROBOT_AI_BUSY_REPLY = "我现在有点忙，请稍后再试";
    // 机器人限流文案
    public static final String ROBOT_AI_LIMIT_REPLY = "你发得太快啦，稍等一下再聊吧";
    // 机器人不支持的消息类型文案
    public static final String ROBOT_AI_NOT_SUPPORTED_REPLY = "抱歉，我目前只能处理文字和图片消息";
    // 机器人ai回复最大长度
    public static final int ROBOT_AI_MAX_LENGTH = 2000;
}
