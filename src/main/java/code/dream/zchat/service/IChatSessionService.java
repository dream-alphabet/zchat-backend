package code.dream.zchat.service;

import code.dream.zchat.entity.po.ChatSession;
import code.dream.zchat.entity.req.chat.SendMsgReq;
import code.dream.zchat.entity.res.chat.ChatMessageRes;
import code.dream.zchat.entity.res.chat.ChatSessionRes;
import com.baomidou.mybatisplus.extension.service.IService;

import java.util.List;

/**
 * <p>
 * 会话表 服务类
 * </p>
 *
 * @author dream
 * @since 2026-02-25
 */
public interface IChatSessionService extends IService<ChatSession> {
    List<ChatSessionRes> getSessionList();

    ChatMessageRes sendMessage(SendMsgReq sendMsgReq, String senderUserId);
}
