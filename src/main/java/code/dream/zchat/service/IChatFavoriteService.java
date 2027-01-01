package code.dream.zchat.service;

import code.dream.zchat.entity.po.ChatFavorite;
import code.dream.zchat.entity.res.chat.ChatFavoriteRes;
import code.dream.zchat.entity.res.common.PageRes;
import com.baomidou.mybatisplus.extension.service.IService;

import java.util.List;

public interface IChatFavoriteService extends IService<ChatFavorite> {
    void add(List<Long> messageIds);

    void remove(Long id);

    PageRes<ChatFavoriteRes> list(int page, int pageSize);
}
