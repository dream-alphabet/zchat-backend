package code.dream.zchat.mapper;

import code.dream.zchat.entity.po.MomentsLike;
import code.dream.zchat.entity.res.moments.MomentsPostCountRes;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * <p>
 * 朋友圈点赞记录 Mapper 接口
 * </p>
 *
 * @author dream
 * @since 2026-08-12
 */
public interface MomentsLikeMapper extends BaseMapper<MomentsLike> {
    /**
     * 一次查出多条动态各自最近的 limit 条点赞（窗口函数，避免按动态逐条查库）
     */
    @Select("<script>"
            + "SELECT post_id, user_id, create_time FROM ("
            + "SELECT post_id, user_id, create_time, "
            + "ROW_NUMBER() OVER (PARTITION BY post_id ORDER BY create_time DESC, user_id) AS rn "
            + "FROM moments_like WHERE post_id IN "
            + "<foreach collection='postIds' item='pid' open='(' separator=',' close=')'>#{pid}</foreach>"
            + ") t WHERE rn &lt;= #{limit} ORDER BY post_id, create_time DESC, user_id"
            + "</script>")
    List<MomentsLike> selectTimelineLikes(@Param("postIds") List<Integer> postIds, @Param("limit") int limit);

    /**
     * 一次查出多条动态的点赞总数
     */
    @Select("<script>"
            + "SELECT post_id AS postId, COUNT(*) AS total FROM moments_like WHERE post_id IN "
            + "<foreach collection='postIds' item='pid' open='(' separator=',' close=')'>#{pid}</foreach>"
            + " GROUP BY post_id"
            + "</script>")
    List<MomentsPostCountRes> countByPostIds(@Param("postIds") List<Integer> postIds);
}
