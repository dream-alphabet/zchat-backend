package code.dream.zchat.mapper;

import code.dream.zchat.entity.po.Group;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * <p>
 * 群组表 Mapper 接口
 * </p>
 *
 * @author dream
 * @since 2026-02-11
 */
public interface GroupMapper extends BaseMapper<Group> {
    @Select("select * from group_info where group_id = #{groupId} for update")
    Group selectByIdForUpdate(@Param("groupId") String groupId);
}
