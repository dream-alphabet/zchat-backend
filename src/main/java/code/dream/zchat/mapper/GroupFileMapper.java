package code.dream.zchat.mapper;

import code.dream.zchat.entity.po.GroupFile;
import code.dream.zchat.entity.res.groupfile.GroupFileRes;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

public interface GroupFileMapper extends BaseMapper<GroupFile> {
    @Select("select count(1) from group_file gf "
            + "join group_info g on g.group_id = gf.group_id and g.status = 0 "
            + "join user_contact uc on uc.user_id = #{userId} and uc.contact_id = gf.group_id "
            + "and uc.contact_type = 1 and uc.status = 1 "
            + "where gf.file_id = #{fileId}")
    int countFileAccess(@Param("fileId") Integer fileId, @Param("userId") String userId);

    @Delete("delete from group_file where group_id = #{groupId}")
    int deleteByGroupId(@Param("groupId") String groupId);

    long countFiles(@Param("groupId") String groupId,
                    @Param("folderId") Long folderId,
                    @Param("searchAll") boolean searchAll,
                    @Param("keyword") String keyword);

    List<GroupFileRes> selectFileList(@Param("groupId") String groupId,
                                      @Param("folderId") Long folderId,
                                      @Param("searchAll") boolean searchAll,
                                      @Param("keyword") String keyword,
                                      @Param("sort") String sort,
                                      @Param("offset") int offset,
                                      @Param("limit") int limit);

    long sumSizeByGroup(@Param("groupId") String groupId);
}
