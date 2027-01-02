package code.dream.zchat.service;

import code.dream.zchat.entity.po.Group;
import code.dream.zchat.entity.req.group.CreateGroupReq;
import code.dream.zchat.entity.req.group.UpdateGroupReq;
import code.dream.zchat.entity.res.contact.UserContactRes;
import code.dream.zchat.entity.res.group.GetGroupSettingsRes;
import com.baomidou.mybatisplus.extension.service.IService;

import java.util.List;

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

    GetGroupSettingsRes getGroupSettings(String groupId);

    List<UserContactRes> searchMember(String groupId, String keywords);

    void dissolve(String groupId);

    void updateGroup(String groupId, UpdateGroupReq updateGroupReq);

    void setAdmin(String groupId, String userId);

    void removeAdmin(String groupId, String userId);

    void removeMember(String groupId, String userId);

    void transferOwner(String groupId, String userId);
}
