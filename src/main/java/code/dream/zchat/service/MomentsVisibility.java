package code.dream.zchat.service;

import code.dream.zchat.entity.enums.ContactPermissionEnum;
import code.dream.zchat.entity.enums.UserContactStatusEnum;
import code.dream.zchat.entity.po.MomentsPost;
import code.dream.zchat.entity.po.UserContact;
import cn.hutool.json.JSONUtil;

/**
 * 朋友圈动态可见性判断（时间线/点赞/评论共用）
 */
public final class MomentsVisibility {
    private MomentsVisibility() {
    }

    public static boolean canView(MomentsPost post, String userId) {
        if (post == null || !Integer.valueOf(0).equals(post.getStatus())) {
            return false;
        }
        // 作者始终可以查看自己的动态（部分可见列表不允许包含自己）
        if (post.getUserId().equals(userId)) {
            return true;
        }
        Integer visibleType = post.getVisibleType();
        if (visibleType == null || visibleType == 0) {
            return true;
        }
        if (visibleType == 1) {
            return false;
        }
        boolean inList = false;
        if (post.getVisibleUsers() != null) {
            try {
                inList = JSONUtil.parseArray(post.getVisibleUsers()).contains(userId);
            } catch (Exception ignored) {
                inList = false;
            }
        }
        if (visibleType == 2) {
            return inList;
        }
        if (visibleType == 3) {
            return !inList;
        }
        return false;
    }

    /**
     * 互动（点赞/评论）权限：作者本人，或好友且对方未将当前用户设为仅聊天，再通过可见性校验
     * contact 为当前用户 -> 作者的好友行；reverseContact 为作者 -> 当前用户的设置行
     */
    public static boolean canInteract(MomentsPost post, String userId, UserContact contact, UserContact reverseContact) {
        if (post == null) {
            return false;
        }
        if (post.getUserId() != null && post.getUserId().equals(userId)) {
            return canView(post, userId);
        }
        if (contact == null || !UserContactStatusEnum.FRIEND.getStatus().equals(contact.getStatus())) {
            return false;
        }
        if (reverseContact != null
                && ContactPermissionEnum.ONLY_CHAT.getPermission().equals(reverseContact.getPermission())) {
            return false;
        }
        return canView(post, userId);
    }
}
