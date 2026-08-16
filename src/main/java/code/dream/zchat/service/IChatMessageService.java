package code.dream.zchat.service;

import code.dream.zchat.entity.po.ChatMessage;
import code.dream.zchat.entity.req.chat.GetMsgListReq;
import code.dream.zchat.entity.req.chat.SearchMsgReq;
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

    /**
     * 搜索聊天记录（文本消息和普通文件消息，排除已撤回消息）
     */
    PageRes<ChatMessageRes> searchMsgList(SearchMsgReq searchMsgReq);

    /**
     * 获取消息所在页码（用于搜索后跳转定位）
     */
    Integer getMsgPageNum(Long messageId, Integer pageSize);
}
