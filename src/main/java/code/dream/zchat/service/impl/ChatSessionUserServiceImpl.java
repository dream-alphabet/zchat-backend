package code.dream.zchat.service.impl;

import code.dream.zchat.entity.po.ChatSessionUser;
import code.dream.zchat.mapper.ChatSessionUserMapper;
import code.dream.zchat.service.IChatSessionUserService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import org.springframework.stereotype.Service;

/**
 * <p>
 * 会话用户表 服务实现类
 * </p>
 *
 * @author dream
 * @since 2026-02-25
 */
@Service
public class ChatSessionUserServiceImpl extends ServiceImpl<ChatSessionUserMapper, ChatSessionUser> implements IChatSessionUserService {

}
