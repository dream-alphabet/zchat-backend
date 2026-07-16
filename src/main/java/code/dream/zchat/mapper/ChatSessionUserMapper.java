package code.dream.zchat.mapper;

import code.dream.zchat.entity.po.ChatSessionUser;
import code.dream.zchat.entity.res.chat.ChatSessionRes;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;

import java.util.List;

/**
 * <p>
 * 会话用户表 Mapper 接口
 * </p>
 *
 * @author dream
 * @since 2026-02-25
 */
public interface ChatSessionUserMapper extends BaseMapper<ChatSessionUser> {
    List<ChatSessionRes> getSessionList(String userId);

    ChatSessionRes getSession(String sessionId, String userId);

    void deleteSessionUser(String userId, String contactId);
}
