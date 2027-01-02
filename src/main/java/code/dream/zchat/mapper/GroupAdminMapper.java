package code.dream.zchat.mapper;

import code.dream.zchat.entity.po.GroupAdmin;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 群管理员 Mapper
 */
public interface GroupAdminMapper extends BaseMapper<GroupAdmin> {
    @Select("select ga.user_id from group_admin ga "
            + "join user_contact uc on uc.user_id = ga.user_id and uc.contact_id = ga.group_id "
            + "and uc.contact_type = 1 and uc.status = 1 "
            + "where ga.group_id = #{groupId} order by ga.create_time asc, ga.user_id asc")
    List<String> selectActiveAdminIds(@Param("groupId") String groupId);

    @Select("select ga.user_id from group_admin ga "
            + "join user_contact uc on uc.user_id = ga.user_id and uc.contact_id = ga.group_id "
            + "and uc.contact_type = 1 and uc.status = 1 "
            + "where ga.group_id = #{groupId} order by ga.create_time asc, ga.user_id asc for share")
    List<String> selectActiveAdminIdsForShare(@Param("groupId") String groupId);

    @Delete("delete from group_admin where group_id = #{groupId}")
    void deleteByGroupId(@Param("groupId") String groupId);

    @Delete("delete from group_admin where group_id = #{groupId} and user_id = #{userId}")
    void deleteByGroupIdAndUserId(@Param("groupId") String groupId, @Param("userId") String userId);
}
