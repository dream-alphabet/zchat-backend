package code.dream.zchat.service;

import code.dream.zchat.entity.po.ChatSession;
import code.dream.zchat.entity.req.chat.SendMsgReq;
import code.dream.zchat.entity.req.chat.UnreadSyncReq;
import code.dream.zchat.entity.res.chat.ChatMessageRes;
import code.dream.zchat.entity.res.chat.ChatSessionRes;
import code.dream.zchat.websocket.entity.UnreadCountDO;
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

    /**
     * 拉黑后立即结束双方当前通话，并通知双方通话页
     */
    void endActiveCallOnBlock(String userId, String contactId);

    List<UnreadCountDO> syncUnread(UnreadSyncReq req);
}
