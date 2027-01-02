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

    // Redis 锁保证多实例下同一用户的 AI 请求也串行，TTL 覆盖单次模型调用
    private static final long REPLY_LOCK_TTL_SECONDS = 300L;
    private static final long REPLY_LOCK_WAIT_MS = 30_000L;
    private static final long REPLY_LOCK_RETRY_MS = 50L;

    @Override
    public void triggerReply(String sessionId, String contactId, Integer messageType, Integer fileType,
                             String messageContent, String fileName, Integer fileId) {
        // 显式提交线程池，队列满时回复机器人繁忙，不静默丢弃也不阻塞发消息接口
        try {
            aiTaskExecutor.execute(() -> handleReply(sessionId, contactId, messageType, fileType,
                    messageContent, fileName, fileId));
        } catch (java.util.concurrent.RejectedExecutionException e) {
            log.warn("机器人ai任务队列已满, contactId: {}", contactId);
            // 队列已满时异步回复繁忙，避免阻塞普通消息发送线程
            java.util.concurrent.CompletableFuture.runAsync(() -> sendReply(contactId, ROBOT_AI_BUSY_REPLY))
                    .exceptionally(ex -> {
                        log.warn("机器人繁忙提示发送失败, contactId: {}", contactId, ex);
                        return null;
                    });
        }
    }

    private void handleReply(String sessionId, String contactId, Integer messageType, Integer fileType,
                             String messageContent, String fileName, Integer fileId) {
        // shortcut: 分布式锁等待上限 30 秒且不续期，超时丢弃本次触发；需要长时间排队时改用消息队列
        String lockKey = AI_REPLY_LOCK_KEY + contactId;
        String lockValue = java.util.UUID.randomUUID().toString();
        if (!acquireReplyLock(lockKey, lockValue)) {
            log.warn("机器人ai处理锁等待超时, contactId: {}", contactId);
            return;
        }
        boolean quotaConsumed = false;
        try {
            // 非文本/图片消息不消耗限流配额, 直接回复提示
            if (!isAiRoute(messageType, fileType)) {
                sendReply(contactId, ROBOT_AI_NOT_SUPPORTED_REPLY);
                return;
            }
            // 限流(每分钟最多rateLimit条)
            if (!redisUtils.tryInc(AI_RATE_LIMIT_KEY + contactId, aiRobotProperties.getRateLimit(), 60)) {
                // 每个限流窗口最多提示一次，避免超限请求放大成大量机器人消息
                if (redisUtils.tryInc(AI_RATE_LIMIT_KEY + contactId + ":notice", 1, 60)) {
                    sendReply(contactId, ROBOT_AI_LIMIT_REPLY);
                }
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
            try {
                redisUtils.removeKeyIfValueMatches(lockKey, lockValue);
            } catch (Exception e) {
                log.warn("释放机器人ai处理锁失败, contactId: {}", contactId, e);
            }
        }
    }

    private boolean acquireReplyLock(String lockKey, String lockValue) {
        long deadline = System.currentTimeMillis() + REPLY_LOCK_WAIT_MS;
        while (true) {
            try {
                if (redisUtils.trySet(lockKey, lockValue, REPLY_LOCK_TTL_SECONDS)) {
                    return true;
                }
            } catch (Exception e) {
                log.warn("获取机器人ai处理锁失败, key: {}", lockKey, e);
                return false;
            }
            if (System.currentTimeMillis() >= deadline) {
                return false;
            }
            try {
                Thread.sleep(REPLY_LOCK_RETRY_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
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
