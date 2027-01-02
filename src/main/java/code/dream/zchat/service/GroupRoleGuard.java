package code.dream.zchat.service;

import code.dream.zchat.entity.po.Group;
import code.dream.zchat.entity.po.UserContact;
import code.dream.zchat.mapper.GroupAdminMapper;
import code.dream.zchat.mapper.UserContactMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 群主/管理员角色查询与清理。
 * 锁群行后的调用必须使用 *ForShare 版本，确保在 MySQL RR 下读到当前数据。
 */
@Component
@RequiredArgsConstructor
public class GroupRoleGuard {
    private final GroupAdminMapper groupAdminMapper;
    private final UserContactMapper userContactMapper;

    public boolean isOwner(Group group, String userId) {
        return group != null && userId != null && userId.equals(group.getGroupOwnerId());
    }

    public boolean isAdminForShare(String groupId, String userId) {
        return userId != null && groupAdminMapper.selectActiveAdminIdsForShare(groupId).contains(userId);
    }

    public List<String> listAdminIds(String groupId) {
        return groupAdminMapper.selectActiveAdminIds(groupId);
    }

    public List<String> listAdminIdsForShare(String groupId) {
        return groupAdminMapper.selectActiveAdminIdsForShare(groupId);
    }

    public UserContact findActiveMemberForShare(String groupId, String userId) {
        return userContactMapper.findActiveGroupMemberForShare(userId, groupId);
    }

    public void deleteAdmin(String groupId, String userId) {
        groupAdminMapper.deleteByGroupIdAndUserId(groupId, userId);
    }

    public void deleteAdmins(String groupId) {
        groupAdminMapper.deleteByGroupId(groupId);
    }
}
