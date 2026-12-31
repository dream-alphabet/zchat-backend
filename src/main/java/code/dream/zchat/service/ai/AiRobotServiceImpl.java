package code.dream.zchat.service.ai;

import code.dream.zchat.config.AiRobotProperties;
import code.dream.zchat.config.AppConfigProperties;
import code.dream.zchat.entity.enums.FileTypeEnum;
import code.dream.zchat.entity.enums.MessageTypeEnum;
import code.dream.zchat.entity.enums.UserContactTypeEnum;
import code.dream.zchat.entity.po.ChatFile;
import code.dream.zchat.entity.req.chat.SendMsgReq;
import code.dream.zchat.mapper.ChatFileMapper;
import code.dream.zchat.service.IChatSessionService;
import code.dream.zchat.utils.StringTools;
import code.dream.zchat.utils.RedisUtils;
import code.dream.zchat.websocket.utils.ChannelContextUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.content.Media;
import org.springframework.stereotype.Service;
import org.springframework.util.MimeType;

import java.io.File;
import java.nio.file.Files;
import java.util.concurrent.locks.ReentrantLock;

import static code.dream.zchat.constants.Constants.*;

/**
 * 机器人ai服务实现
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AiRobotServiceImpl implements IAiRobotService {
    private final ChatClient chatClient;
    private final IChatSessionService chatSessionService;
    private final RedisUtils redisUtils;
    private final ChannelContextUtils channelContextUtils;
    private final ChatFileMapper chatFileMapper;
    private final AppConfigProperties appConfigProperties;
    private final AiRobotProperties aiRobotProperties;
    private final java.util.concurrent.Executor aiTaskExecutor;

    // 按用户分段锁：同一用户串行处理防止上下文错乱，固定数组避免锁表随历史用户数增长
    // 锁内包含外部 AI 请求，段数取大一些降低无关用户碰撞等待
    private static final int LOCK_STRIPES = 512;
    private static final ReentrantLock[] USER_LOCKS = new ReentrantLock[LOCK_STRIPES];

    static {
        for (int i = 0; i < USER_LOCKS.length; i++) {
            USER_LOCKS[i] = new ReentrantLock();
        }
    }

    private static ReentrantLock userLock(String userId) {
        return USER_LOCKS[(userId.hashCode() & 0x7fffffff) % LOCK_STRIPES];
    }

    @Override
    public void triggerReply(String sessionId, String contactId, Integer messageType, Integer fileType,
                             String messageContent, String fileName, Integer fileId) {
        // 显式提交线程池，队列满时回复机器人繁忙，不静默丢弃也不阻塞发消息接口
        try {
            aiTaskExecutor.execute(() -> handleReply(sessionId, contactId, messageType, fileType,
                    messageContent, fileName, fileId));
        } catch (java.util.concurrent.RejectedExecutionException e) {
            log.warn("机器人ai任务队列已满, contactId: {}", contactId);
            try {
                sendReply(contactId, ROBOT_AI_BUSY_REPLY);
            } catch (Exception ex) {
                log.error("发送机器人繁忙提示失败, contactId: {}", contactId, ex);
            }
        }
    }

    private void handleReply(String sessionId, String contactId, Integer messageType, Integer fileType,
                             String messageContent, String fileName, Integer fileId) {
        // 同一用户串行处理
        ReentrantLock lock = userLock(contactId);
        lock.lock();
        boolean quotaConsumed = false;
        try {
            // 非文本/图片消息不消耗限流配额, 直接回复提示
            if (!isAiRoute(messageType, fileType)) {
                sendReply(contactId, ROBOT_AI_NOT_SUPPORTED_REPLY);
                return;
            }
            // 限流(每分钟最多rateLimit条)
            if (!redisUtils.tryInc(AI_RATE_LIMIT_KEY + contactId, aiRobotProperties.getRateLimit(), 60)) {
                sendReply(contactId, ROBOT_AI_LIMIT_REPLY);
                return;
            }
            quotaConsumed = true;
            // 推送正在输入状态
            channelContextUtils.sendAiTyping(contactId, sessionId);
            // 生成回复并发送
            sendReply(contactId, generateReply(sessionId, fileType,
                    messageContent, fileName, fileId));
        } catch (Exception e) {
            log.error("机器人ai回复失败, contactId: {}, sessionId: {}", contactId, sessionId, e);
            // 仅回退本次已消耗的配额，避免提示分支失败时误减配额
            if (quotaConsumed) {
                redisUtils.decr(AI_RATE_LIMIT_KEY + contactId);
            }
            sendReply(contactId, ROBOT_AI_BUSY_REPLY);
        } finally {
            lock.unlock();
        }
    }

    // 是否为需要调用ai的消息类型
    private boolean isAiRoute(Integer messageType, Integer fileType) {
        if (MessageTypeEnum.TEXT.getType().equals(messageType)) {
            return true;
        }
        return MessageTypeEnum.FILE.getType().equals(messageType)
                && FileTypeEnum.IMAGE.getType().equals(fileType);
    }

    // 生成回复内容
    private String generateReply(String sessionId, Integer fileType,
                                 String messageContent, String fileName, Integer fileId) {
        // 图片消息的占位文本("[图片]")对模型无意义, 换成描述文本, 避免会话记忆里留下无意义内容
        String promptText = messageContent;
        if (FileTypeEnum.IMAGE.getType().equals(fileType)) {
            promptText = StringTools.isEmpty(fileName)
                    ? "用户发送了一张图片"
                    : "用户发送了一张图片(" + fileName + ")";
        }
        // 构建用户消息
        UserMessage.Builder userBuilder = UserMessage.builder().text(promptText);
        // 图片消息, 读取图片作为多模态输入(失败降级为纯文本)
        if (FileTypeEnum.IMAGE.getType().equals(fileType)) {
            Media media = loadImageMedia(fileId, fileName);
            if (media != null) {
                userBuilder.media(media);
            }
        }
        // 调用ai(带会话记忆)
        String content = chatClient.prompt().messages(userBuilder.build())
                .advisors(a -> a.param(ChatMemory.CONVERSATION_ID, sessionId))
                .call().content();
        // 空响应兜底
        if (content == null || content.isBlank()) {
            return ROBOT_AI_BUSY_REPLY;
        }
        // 超长截断：按 code point 计数，避免把 emoji 切成孤立代理导致入库失败
        if (content.codePointCount(0, content.length()) > ROBOT_AI_MAX_LENGTH) {
            content = StringTools.substringByCodePoints(content, ROBOT_AI_MAX_LENGTH);
        }
        return content;
    }

    // 读取图片文件为多模态输入(失败返回null)
    private Media loadImageMedia(Integer fileId, String fileName) {
        try {
            if (fileId == null || fileName == null) {
                return null;
            }
            ChatFile chatFile = chatFileMapper.selectById(fileId);
            if (chatFile == null) {
                return null;
            }
            // 图片保存路径: 文件目录/messages/{fileId}{后缀}（磁盘文件名保留原始大小写）
            int index = fileName.lastIndexOf(".");
            String ext = index == -1 ? "" : fileName.substring(index);
            String path = appConfigProperties.getFileFolder() + "/" + MESSAGE_FOLDER + "/" + fileId + ext;
            File file = new File(path);
            if (!file.exists()) {
                return null;
            }
            // 图片过大不送多模态模型，降级为纯文本，避免并发读大文件占用大量堆内存
            if (file.length() > 5 * 1024 * 1024) {
                return null;
            }
            byte[] bytes = Files.readAllBytes(file.toPath());
            // 后缀映射mimeType
            String mimeType = switch (ext.toLowerCase(java.util.Locale.ROOT)) {
                case ".jpg", ".jpeg" -> "image/jpeg";
                case ".gif" -> "image/gif";
                case ".webp" -> "image/webp";
                case ".bmp" -> "image/bmp";
                default -> "image/png";
            };
            return Media.builder().mimeType(MimeType.valueOf(mimeType)).data(bytes).build();
        } catch (Exception e) {
            log.warn("读取图片失败, fileId: {}", fileId, e);
            return null;
        }
    }

    // 以机器人身份发送回复消息
    private void sendReply(String contactId, String content) {
        SendMsgReq sendMsgReq = new SendMsgReq();
        sendMsgReq.setContactId(contactId);
        sendMsgReq.setContactType(UserContactTypeEnum.USER.getType());
        sendMsgReq.setMessageType(MessageTypeEnum.TEXT.getType());
        sendMsgReq.setMessageContent(content);
        chatSessionService.sendMessage(sendMsgReq, ROBOT_USER_ID);
    }
}
