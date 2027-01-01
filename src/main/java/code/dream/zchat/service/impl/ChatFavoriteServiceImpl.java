package code.dream.zchat.service.impl;

import code.dream.zchat.controller.FileController;
import code.dream.zchat.entity.enums.MessageStatusEnum;
import code.dream.zchat.entity.enums.MessageTypeEnum;
import code.dream.zchat.entity.enums.UserContactTypeEnum;
import code.dream.zchat.entity.po.ChatFavorite;
import code.dream.zchat.entity.po.ChatRecordFile;
import code.dream.zchat.entity.po.ChatSessionUser;
import code.dream.zchat.entity.po.UserContact;
import code.dream.zchat.entity.res.chat.ChatFavoriteRes;
import code.dream.zchat.entity.res.chat.ChatMessageRes;
import code.dream.zchat.entity.res.common.PageRes;
import code.dream.zchat.exception.AppException;
import code.dream.zchat.mapper.ChatFavoriteMapper;
import code.dream.zchat.mapper.ChatMessageMapper;
import code.dream.zchat.mapper.ChatSessionUserMapper;
import code.dream.zchat.mapper.UserContactMapper;
import code.dream.zchat.service.IChatFavoriteService;
import code.dream.zchat.utils.TransactionUtils;
import code.dream.zchat.utils.UserContextUtils;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class ChatFavoriteServiceImpl extends ServiceImpl<ChatFavoriteMapper, ChatFavorite>
        implements IChatFavoriteService {
    // 可收藏的消息类型，与后端撤回白名单一致：文本、文件(图片/视频/普通文件)、名片、语音、聊天记录
    private static final Set<Integer> FAVORITE_TYPES = Set.of(
            MessageTypeEnum.TEXT.getType(),
            MessageTypeEnum.FILE.getType(),
            MessageTypeEnum.PERSONAL_CARD.getType(),
            MessageTypeEnum.VOICE.getType(),
            MessageTypeEnum.CHAT_RECORD.getType());

    private final ChatFavoriteMapper chatFavoriteMapper;
    private final ChatMessageMapper chatMessageMapper;
    private final ChatSessionUserMapper chatSessionUserMapper;
    private final UserContactMapper userContactMapper;

    @Override
    @Transactional
    public void add(List<Long> messageIds) {
        if (messageIds == null || messageIds.isEmpty()) {
            return;
        }
        String userId = UserContextUtils.getUser().getUserId();
        Set<Long> uniqueIds = new LinkedHashSet<>();
        for (Long messageId : messageIds) {
            if (messageId == null || messageId <= 0) {
                throw new AppException("消息不存在");
            }
            uniqueIds.add(messageId);
        }
        List<Long> ids = new ArrayList<>(uniqueIds);
        // 先批量查消息并收集会话/群关系，访问校验放在状态/类型校验之前，避免向无权用户泄露他人消息信息
        Map<Long, ChatMessageRes> messageMap = new HashMap<>();
        for (ChatMessageRes message : chatMessageMapper.selectChatMessagesByIds(ids, userId)) {
            messageMap.put(message.getMessageId(), message);
        }
        Set<String> sessionIds = new HashSet<>();
        Set<String> groupIds = new HashSet<>();
        for (Long messageId : ids) {
            ChatMessageRes message = messageMap.get(messageId);
            if (message == null) {
                throw new AppException("消息不存在");
            }
            sessionIds.add(message.getSessionId());
            if (UserContactTypeEnum.GROUP.getType().equals(message.getContactType())) {
                groupIds.add(message.getContactId());
            }
        }
        Map<String, ChatSessionUser> sessionMap = chatSessionUserMapper.selectList(
                        new LambdaQueryWrapper<ChatSessionUser>()
                                .eq(ChatSessionUser::getUserId, userId)
                                .in(ChatSessionUser::getSessionId, sessionIds))
                .stream().collect(Collectors.toMap(ChatSessionUser::getSessionId, s -> s, (a, b) -> a));
        Map<String, UserContact> groupMap = groupIds.isEmpty() ? Collections.emptyMap()
                : userContactMapper.selectList(new LambdaQueryWrapper<UserContact>()
                                .eq(UserContact::getUserId, userId)
                                .in(UserContact::getContactId, groupIds))
                        .stream().collect(Collectors.toMap(UserContact::getContactId, c -> c, (a, b) -> a));
        Set<Long> existing = new HashSet<>(chatFavoriteMapper.selectMessageIdsByUser(userId, ids));
        // 聊天记录快照引用的文件一次批量查出，避免每条聊天记录单独查库
        List<Long> newRecordIds = new ArrayList<>();
        for (Long messageId : ids) {
            if (!existing.contains(messageId)
                    && MessageTypeEnum.CHAT_RECORD.getType().equals(messageMap.get(messageId).getMessageType())) {
                newRecordIds.add(messageId);
            }
        }
        Map<Long, List<Integer>> recordFiles = new HashMap<>();
        if (!newRecordIds.isEmpty()) {
            for (ChatRecordFile recordFile : chatMessageMapper.selectRecordFilesByMessageIds(newRecordIds)) {
                recordFiles.computeIfAbsent(recordFile.getMessageId(), k -> new ArrayList<>())
                        .add(recordFile.getFileId());
            }
        }
        long now = System.currentTimeMillis();
        for (Long messageId : ids) {
            ChatMessageRes message = messageMap.get(messageId);
            // 与消息历史一致：用户仍在会话中，且消息不早于清空会话/入群时间
            ChatSessionUser sessionUser = sessionMap.get(message.getSessionId());
            Long clearTime = sessionUser == null ? null : sessionUser.getClearTime();
            if (sessionUser == null || (clearTime != null && clearTime > 0
                    && message.getSendTime() != null && message.getSendTime() < clearTime)) {
                throw new AppException("消息不存在");
            }
            if (UserContactTypeEnum.GROUP.getType().equals(message.getContactType())) {
                UserContact groupContact = groupMap.get(message.getContactId());
                if (groupContact == null || groupContact.getCreateTime() == null
                        || message.getSendTime() == null
                        || message.getSendTime() < groupContact.getCreateTime()) {
                    throw new AppException("消息不存在");
                }
            }
            if (!MessageStatusEnum.SENT.getStatus().equals(message.getStatus())) {
                throw new AppException("消息状态异常");
            }
            if (!FAVORITE_TYPES.contains(message.getMessageType())) {
                throw new AppException("该类型消息不能收藏");
            }
            // 重复收藏保持首次收藏时的快照，不覆盖
            if (existing.contains(messageId)) {
                continue;
            }
            ChatFavorite favorite = new ChatFavorite();
            favorite.setUserId(userId);
            favorite.setMessageId(messageId);
            favorite.setMessageType(message.getMessageType());
            favorite.setMessageContent(message.getMessageContent());
            favorite.setSendUserId(message.getSendUserId());
            favorite.setSendUserNickname(message.getSendUserNickname());
            favorite.setSendTime(message.getSendTime());
            favorite.setContactId(message.getContactId());
            favorite.setContactType(message.getContactType());
            favorite.setFileId(message.getFileId());
            favorite.setFileName(message.getFileName());
            favorite.setFileType(message.getFileType());
            favorite.setFileSize(message.getFileSize());
            favorite.setData(message.getData());
            favorite.setCreateTime(now);
            try {
                chatFavoriteMapper.insert(favorite);
            } catch (DuplicateKeyException e) {
                // 并发重复收藏由唯一键兜底，保留先到的那条
                continue;
            }
            // 收藏快照引用的文件单独记录，清空会话/删除好友后收藏中的媒体仍可访问
            List<Integer> fileIds = new ArrayList<>();
            if (message.getFileId() != null) {
                fileIds.add(message.getFileId());
            }
            if (MessageTypeEnum.CHAT_RECORD.getType().equals(message.getMessageType())) {
                fileIds.addAll(recordFiles.getOrDefault(messageId, Collections.emptyList()));
            }
            if (!fileIds.isEmpty()) {
                chatFavoriteMapper.insertFiles(favorite.getId(), fileIds);
            }
        }
    }

    @Override
    @Transactional
    public void remove(Long id) {
        String userId = UserContextUtils.getUser().getUserId();
        if (id == null || id <= 0) {
            return;
        }
        if (chatFavoriteMapper.deleteByIdAndUser(id, userId) > 0) {
            chatFavoriteMapper.deleteFilesByFavoriteId(id);
            TransactionUtils.afterCommit(() -> FileController.evictUser(userId));
        }
    }

    @Override
    public PageRes<ChatFavoriteRes> list(int page, int pageSize) {
        String userId = UserContextUtils.getUser().getUserId();
        IPage<ChatFavoriteRes> res = chatFavoriteMapper.selectFavoritePage(new Page<>(page, pageSize), userId);
        for (ChatFavoriteRes item : res.getRecords()) {
            if (Integer.valueOf(1).equals(item.getInvalid())) {
                // 原消息已撤回：不再下发收藏时的内容或文件信息
                item.setMessageContent("");
                item.setData(null);
                item.setFileId(null);
                item.setFileName(null);
                item.setFileType(null);
                item.setFileSize(null);
            }
        }
        return PageRes.fromPage(res);
    }
}
