package code.dream.zchat.mapper;

import code.dream.zchat.entity.po.ChatMessage;
import code.dream.zchat.entity.res.chat.ChatMessageRes;
import code.dream.zchat.websocket.entity.UnreadCountDO;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * <p>
 * 聊天消息表 Mapper 接口
 * </p>
 *
 * @author dream
 * @since 2026-03-02
 */
public interface ChatMessageMapper extends BaseMapper<ChatMessage> {
    IPage<ChatMessageRes> selectChatMessages(IPage<ChatMessageRes> page, @Param("sessionId") String sessionId, @Param("maxMessageId") Long maxMessageId, @Param("currUserId") String currUserId);

    ChatMessageRes selectChatMessageById(@Param("messageId") Long messageId, @Param("currUserId") String currUserId);

    /**
     * 搜索聊天记录（文本消息和普通文件消息，排除已撤回消息）
     */
    IPage<ChatMessageRes> searchMsgList(IPage<ChatMessageRes> page, @Param("sessionId") String sessionId, @Param("keyword") String keyword, @Param("status") Integer status, @Param("currUserId") String currUserId);

    /**
     * 统计比指定消息更新的消息数量（用于计算消息所在页码）
     */
    Integer countMsgAbove(@Param("sessionId") String sessionId, @Param("messageId") Long messageId);

    List<UnreadCountDO> getUnreadCount(@Param("userId") String userId,
                                       @Param("groupIds") List<String> groupIds,
                                       @Param("lastOffTime") Long lastOffTime);

    @Update("update zchat.chat_message set data = #{data} where message_id = #{messageId}")
    void updateMessageData(@Param("messageId") Long messageId, @Param("data") String data);
}
