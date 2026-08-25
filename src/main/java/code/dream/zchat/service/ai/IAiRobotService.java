package code.dream.zchat.service.ai;

/**
 * 机器人ai服务
 */
public interface IAiRobotService {
    /**
     * 触发机器人回复(异步)
     * @param sessionId 会话id
     * @param contactId 联系人id(用户id)
     * @param messageType 消息类型
     * @param fileType 文件类型(图片消息时为图片类型)
     * @param messageContent 消息内容
     * @param fileName 文件名(图片消息时有效)
     * @param fileId 文件id(图片消息时有效)
     */
    void triggerReply(String sessionId, String contactId, Integer messageType, Integer fileType,
                      String messageContent, String fileName, Integer fileId);
}
