package code.dream.zchat.mapper;

import code.dream.zchat.entity.po.ChatFile;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;

/**
 * <p>
 * 聊天文件表 Mapper 接口
 * </p>
 *
 * @author dream
 * @since 2026-03-14
 */
public interface ChatFileMapper extends BaseMapper<ChatFile> {
    ChatFile getByHashAndSize(String hash, long size);
}
