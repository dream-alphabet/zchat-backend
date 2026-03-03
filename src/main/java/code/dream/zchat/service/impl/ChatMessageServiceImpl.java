package code.dream.zchat.service.impl;

import code.dream.zchat.entity.po.ChatMessage;
import code.dream.zchat.mapper.ChatMessageMapper;
import code.dream.zchat.service.IChatMessageService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import org.springframework.stereotype.Service;

/**
 * <p>
 * 聊天消息表 服务实现类
 * </p>
 *
 * @author dream
 * @since 2026-03-02
 */
@Service
public class ChatMessageServiceImpl extends ServiceImpl<ChatMessageMapper, ChatMessage> implements IChatMessageService {

}
