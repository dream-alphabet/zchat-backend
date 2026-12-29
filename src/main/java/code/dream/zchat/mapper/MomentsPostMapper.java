package code.dream.zchat.mapper;

import code.dream.zchat.entity.po.MomentsPost;
import code.dream.zchat.entity.res.moments.MomentsTimelineRes;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * <p>
 * 朋友圈动态表 Mapper 接口
 * </p>
 *
 * @author dream
 * @since 2026-08-11
 */
public interface MomentsPostMapper extends BaseMapper<MomentsPost> {
    List<MomentsTimelineRes> getTimeline(
            @Param("currentUserId") String currentUserId,
            @Param("offset") long offset,
            @Param("limit") int limit
    );

    long getTimelineCount(
            @Param("currentUserId") String currentUserId
    );

    int getUnreadCount(
            @Param("currentUserId") String currentUserId,
            @Param("lastOffTime") Long lastOffTime
    );

    List<MomentsTimelineRes> getUserTimeline(
            @Param("targetUserId") String targetUserId,
            @Param("currentUserId") String currentUserId,
            @Param("offset") long offset,
            @Param("limit") int limit
    );

    long getUserTimelineCount(
            @Param("targetUserId") String targetUserId,
            @Param("currentUserId") String currentUserId
    );

    /**
     * 锁定动态行：评论新增与评论级联删除按动态串行，避免在已删除评论下插入孤儿回复
     */
    @Select("select * from moments_post where id = #{id} for update")
    MomentsPost selectByIdForUpdate(@Param("id") Integer id);

    /**
     * 当前用户是否可访问某朋友圈文件：作者本人，或为好友（未被对方设为仅聊天）且动态未删、可见
     */
    @Select("SELECT COUNT(*) FROM moments_media mm "
            + "JOIN moments_post mp ON mm.post_id = mp.id "
            + "WHERE mm.file_id = #{fileId} AND mp.status = 0 AND ("
            + "  mp.user_id = #{userId} "
            + "  OR (mp.visible_type = 0) "
            + "  OR (mp.visible_type = 2 AND JSON_CONTAINS(mp.visible_users, JSON_QUOTE(#{userId}))) "
            + "  OR (mp.visible_type = 3 AND NOT JSON_CONTAINS(mp.visible_users, JSON_QUOTE(#{userId})))"
            + ") AND (mp.user_id = #{userId} OR EXISTS ("
            + "  SELECT 1 FROM user_contact uc WHERE uc.user_id = #{userId} AND uc.contact_id = mp.user_id "
            + "  AND uc.contact_type = 0 AND uc.status = 1 AND NOT EXISTS ("
            + "    SELECT 1 FROM user_contact r WHERE r.user_id = mp.user_id AND r.contact_id = #{userId} "
            + "    AND r.contact_type = 0 AND r.permission = 1"
            + "  )"
            + "))")
    int countAccessibleMomentsFile(@Param("fileId") Integer fileId, @Param("userId") String userId);
}
