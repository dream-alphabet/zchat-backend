package code.dream.zchat.mapper;

import code.dream.zchat.entity.po.MomentsPost;
import code.dream.zchat.entity.res.moments.MomentsTimelineRes;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;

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
            @Param("userIds") List<String> userIds,
            @Param("currentUserId") String currentUserId,
            @Param("offset") int offset,
            @Param("limit") int limit
    );

    long getTimelineCount(
            @Param("userIds") List<String> userIds,
            @Param("currentUserId") String currentUserId
    );

    int getUnreadCount(
            @Param("userIds") List<String> userIds,
            @Param("currentUserId") String currentUserId,
            @Param("lastOffTime") Long lastOffTime
    );

    List<MomentsTimelineRes> getUserTimeline(
            @Param("targetUserId") String targetUserId,
            @Param("currentUserId") String currentUserId,
            @Param("offset") int offset,
            @Param("limit") int limit
    );

    long getUserTimelineCount(
            @Param("targetUserId") String targetUserId,
            @Param("currentUserId") String currentUserId
    );
}
