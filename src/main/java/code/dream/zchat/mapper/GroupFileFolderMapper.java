package code.dream.zchat.mapper;

import code.dream.zchat.entity.po.GroupFileFolder;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

public interface GroupFileFolderMapper extends BaseMapper<GroupFileFolder> {
    @Delete("delete from group_file_folder where group_id = #{groupId}")
    int deleteByGroupId(@Param("groupId") String groupId);

    @Select("select * from group_file_folder where group_id = #{groupId} order by create_time desc, id desc")
    List<GroupFileFolder> selectByGroupId(@Param("groupId") String groupId);
}
