package code.dream.zchat.service;

import code.dream.zchat.entity.po.Group;
import code.dream.zchat.entity.req.group.CreateGroupReq;
import com.baomidou.mybatisplus.extension.service.IService;

/**
 * <p>
 * 群组表 服务类
 * </p>
 *
 * @author dream
 * @since 2026-02-11
 */
public interface IGroupService extends IService<Group> {
    void createGroup(CreateGroupReq createGroupReq);
}
