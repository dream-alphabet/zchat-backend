package code.dream.zchat.mapper;

import code.dream.zchat.entity.po.MomentsComment;
import code.dream.zchat.entity.res.moments.MomentsPostCountRes;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * <p>
 * 评论表 Mapper 接口
 * </p>
 *
 * @author dream
 * @since 2026-08-12
 */
public interface MomentsCommentMapper extends BaseMapper<MomentsComment> {
    /**
     * 锁定评论行（当前读，不建立一致性快照），用于删除评论时先于动态行加锁
     */
    @Select("select * from moments_comment where id = #{id} for update")
    MomentsComment selectByIdForUpdate(@Param("id") Integer id);

    /**
     * 一次查出多条动态各自最近的 limit 条正常评论（窗口函数，按时间正序返回）
     */
    @Select("<script>"
            + "SELECT id, post_id, user_id, parent_id, reply_to_user_id, content, status, create_time FROM ("
            + "SELECT id, post_id, user_id, parent_id, reply_to_user_id, content, status, create_time, "
            + "ROW_NUMBER() OVER (PARTITION BY post_id ORDER BY create_time DESC, id DESC) AS rn "
            + "FROM moments_comment WHERE status = 0 AND post_id IN "
            + "<foreach collection='postIds' item='pid' open='(' separator=',' close=')'>#{pid}</foreach>"
            + ") t WHERE rn &lt;= #{limit} ORDER BY post_id, create_time, id"
            + "</script>")
    List<MomentsComment> selectTimelineComments(@Param("postIds") List<Integer> postIds, @Param("limit") int limit);

    /**
     * 一次查出多条动态的正常评论总数
     */
    @Select("<script>"
            + "SELECT post_id AS postId, COUNT(*) AS total FROM moments_comment WHERE status = 0 AND post_id IN "
            + "<foreach collection='postIds' item='pid' open='(' separator=',' close=')'>#{pid}</foreach>"
            + " GROUP BY post_id"
            + "</script>")
    List<MomentsPostCountRes> countByPostIds(@Param("postIds") List<Integer> postIds);

    /**
     * 按父评论批量查有效子评论 id，用于分批级联删除，避免整帖评论载入内存
     */
    @Select("<script>"
            + "SELECT id FROM moments_comment WHERE status = 0 AND parent_id IN "
            + "<foreach collection='parentIds' item='pid' open='(' separator=',' close=')'>#{pid}</foreach>"
            + "</script>")
    List<Integer> selectChildIds(@Param("parentIds") List<Integer> parentIds);

    /**
     * 批量标记评论删除
     */
    @Update("<script>"
            + "UPDATE moments_comment SET status = -1 WHERE status = 0 AND id IN "
            + "<foreach collection='ids' item='id' open='(' separator=',' close=')'>#{id}</foreach>"
            + "</script>")
    int markDeletedByIds(@Param("ids") List<Integer> ids);
}
