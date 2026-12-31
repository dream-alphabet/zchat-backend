package code.dream.zchat.utils;

import code.dream.zchat.entity.enums.UserContactTypeEnum;
import org.springframework.util.DigestUtils;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Arrays;

import static code.dream.zchat.constants.Constants.GROUP_ID_LENGTH;
import static code.dream.zchat.constants.Constants.USER_ID_LENGTH;

/**
 * 字符串工具类
 */
public class StringTools {
    private StringTools() {
    }

    /**
     * 生成id
     *
     * @param prefix 前缀
     * @return id
     */
    // 用户/群 id 会被二维码、搜索和推送引用，用密码学随机源避免可预测
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    public static String generateID(String prefix, int length) {
        StringBuilder sb = new StringBuilder(prefix.length() + length);
        sb.append(prefix);
        for (int i = 0; i < length; i++) {
            sb.append(SECURE_RANDOM.nextInt(10));
        }
        return sb.toString();
    }

    /**
     * 生成用户id
     *
     * @return 用户id
     */
    public static String getUserId() {
        return generateID(UserContactTypeEnum.USER.getPrefix(), USER_ID_LENGTH);
    }

    /**
     * 生成群聊id
     *
     * @return 群聊id
     */
    public static String getGroupId() {
        return generateID(UserContactTypeEnum.GROUP.getPrefix(), GROUP_ID_LENGTH);
    }

    /**
     * 生成私聊会话id
     *
     * @param userIds 双方用户id
     * @return 私聊会话id
     */
    public static String getChatSessionId(String[] userIds) {
        Arrays.sort(userIds);
        return md5(String.join("", userIds));
    }

    /**
     * 生成群聊会话id
     *
     * @param groupId 群聊id
     * @return 群聊会话id
     */
    public static String getGroupChatSessionId(String groupId) {
        return md5(groupId);
    }

    /**
     * 字符串是否为空
     *
     * @param str 字符串
     * @return 是否为空
     */
    public static boolean isEmpty(String str) {
        if (str == null || str.isEmpty()) {
            return true;
        }
        return str.trim().isEmpty();
    }

    /**
     * 按 code point 截断（与 MySQL varchar 字符计数一致），不切开代理对
     */
    public static String substringByCodePoints(String str, int maxLength) {
        if (str == null || maxLength <= 0) {
            return str == null ? null : "";
        }
        if (str.codePointCount(0, str.length()) <= maxLength) {
            return str;
        }
        int end = str.offsetByCodePoints(0, maxLength);
        return str.substring(0, end);
    }

    /**
     * md5加密
     * @param str 待加密字符串
     * @return 加密后字符串
     */
    public static String md5(String str) {
        if (isEmpty(str)) {
            return "";
        }
        return DigestUtils.md5DigestAsHex(str.getBytes(StandardCharsets.UTF_8));
    }
}
