package code.dream.zchat.mapper;

import code.dream.zchat.entity.po.ChatMessage;
import code.dream.zchat.entity.res.chat.ChatMessageRes;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import org.apache.ibatis.annotations.Param;

/**
 * <p>
 * 聊天消息表 Mapper 接口
 * </p>
 *
 * @author dream
 * @since 2026-03-02
 */
public interface ChatMessageMapper extends BaseMapper<ChatMessage> {
    IPage<ChatMessageRes> selectChatMessages(IPage<ChatMessageRes> page, @Param("sessionId") String sessionId, @Param("maxMessageId") Long maxMessageId);

    ChatMessageRes getChatMessageById(@Param("messageId") Long messageId);
}
