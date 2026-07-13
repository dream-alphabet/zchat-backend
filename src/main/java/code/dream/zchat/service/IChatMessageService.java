package code.dream.zchat.service;

import code.dream.zchat.entity.po.ChatMessage;
import code.dream.zchat.entity.req.chat.GetMsgListReq;
import code.dream.zchat.entity.req.chat.ShareMsgReq;
import code.dream.zchat.entity.res.chat.ChatMessageRes;
import code.dream.zchat.entity.res.common.PageRes;
import com.baomidou.mybatisplus.extension.service.IService;

/**
 * <p>
 * 聊天消息表 服务类
 * </p>
 *
 * @author dream
 * @since 2026-03-02
 */
public interface IChatMessageService extends IService<ChatMessage> {
    PageRes<ChatMessageRes> getMsgList(GetMsgListReq getMsgListReq);

    void recall(Long messageId);

    ChatMessageRes share(ShareMsgReq shareMsgReq);
}
