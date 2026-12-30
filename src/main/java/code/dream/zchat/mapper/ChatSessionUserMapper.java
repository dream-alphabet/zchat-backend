package code.dream.zchat.mapper;

import code.dream.zchat.entity.po.ChatSessionUser;
import code.dream.zchat.entity.res.chat.ChatSessionRes;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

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

    // 重复插入时只更新 session_id，保留用户已有的 clear_time，避免重新加好友后恢复已清空历史
    @Insert("insert into chat_session_user(user_id, contact_id, session_id, clear_time) "
            + "values (#{userId}, #{contactId}, #{sessionId}, 0) "
            + "on duplicate key update session_id = values(session_id)")
    void upsertSessionUser(@Param("userId") String userId, @Param("contactId") String contactId,
                           @Param("sessionId") String sessionId);

    // 只清空当前用户视角：标记会话清空时间，不删除消息、不影响对方历史
    @Update("update chat_session_user set clear_time = #{clearTime} "
            + "where user_id = #{userId} and contact_id = #{contactId}")
    void clearSessionUser(@Param("userId") String userId, @Param("contactId") String contactId,
                          @Param("clearTime") long clearTime);
}
