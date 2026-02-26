package code.dream.zchat.service.impl;

import code.dream.zchat.entity.enums.UserContactTypeEnum;
import code.dream.zchat.entity.po.ChatSession;
import code.dream.zchat.entity.po.ChatSessionUser;
import code.dream.zchat.entity.po.User;
import code.dream.zchat.entity.res.chat.ChatSessionRes;
import code.dream.zchat.mapper.ChatSessionMapper;
import code.dream.zchat.mapper.ChatSessionUserMapper;
import code.dream.zchat.service.IChatSessionService;
import code.dream.zchat.utils.UserContextUtils;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Objects;

/**
 * <p>
 * 会话表 服务实现类
 * </p>
 *
 * @author dream
 * @since 2026-02-25
 */
@Service
@RequiredArgsConstructor
public class ChatSessionServiceImpl extends ServiceImpl<ChatSessionMapper, ChatSession> implements IChatSessionService {
    private final ChatSessionUserMapper chatSessionUserMapper;

    @Override
    public List<ChatSessionRes> getSessionList() {
        // 当前用户
        User currUser = UserContextUtils.getUser();
        LambdaQueryWrapper<ChatSessionUser> queryWrapper = new LambdaQueryWrapper<>();
        queryWrapper.eq(ChatSessionUser::getUserId, currUser.getUserId());
        List<ChatSessionUser> chatSessionUsers = chatSessionUserMapper.selectList(queryWrapper);
        return chatSessionUsers.stream().map(chatSessionUser -> {
            ChatSessionRes chatSessionRes = new ChatSessionRes();
            String contactId = chatSessionUser.getContactId();
            UserContactTypeEnum contactTypeEnum = UserContactTypeEnum.getByPrefix(contactId);
            String sessionId = chatSessionUser.getSessionId();
            ChatSession chatSession = getById(sessionId);
            chatSessionRes.setSessionId(sessionId);
            chatSessionRes.setLastMessage(chatSession.getLastMessage());
            chatSessionRes.setLastReceiveTime(chatSession.getLastReceiveTime());
            chatSessionRes.setContactId(contactId);
            chatSessionRes.setContactType(Objects.requireNonNullElse(contactTypeEnum, UserContactTypeEnum.USER).getType());
            chatSessionRes.setContactName(chatSessionUser.getContactName());
            return chatSessionRes;
        }).toList();
    }
}
