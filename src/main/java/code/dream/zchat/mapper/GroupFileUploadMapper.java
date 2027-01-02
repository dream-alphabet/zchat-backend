package code.dream.zchat.mapper;

import code.dream.zchat.entity.po.GroupFileUpload;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import java.util.List;

public interface GroupFileUploadMapper extends BaseMapper<GroupFileUpload> {

    @Delete("delete from group_file_upload where group_id = #{groupId}")
    int deleteByGroupId(@Param("groupId") String groupId);

    @Select("<script>"
            + "select * from group_file_upload "
            + "where user_id = #{userId} and group_id = #{groupId} and status = 0 "
            + "and expire_time &gt; #{now} and file_name = #{fileName} and file_size = #{fileSize} "
            + "and fingerprint = #{fingerprint} "
            + "<choose>"
            + "<when test='folderId == null'>and folder_id is null</when>"
            + "<otherwise>and folder_id = #{folderId}</otherwise>"
            + "</choose> "
            + "order by create_time desc limit 1"
            + "</script>")
    GroupFileUpload selectActiveForResume(@Param("userId") String userId,
                                          @Param("groupId") String groupId,
                                          @Param("folderId") Long folderId,
                                          @Param("fileName") String fileName,
                                          @Param("fileSize") Long fileSize,
                                          @Param("fingerprint") String fingerprint,
                                          @Param("now") long now);

    @Select("select * from group_file_upload where upload_id = #{uploadId} for update")
    GroupFileUpload selectByUploadIdForUpdate(@Param("uploadId") String uploadId);

    @Select("select upload_id from group_file_upload where expire_time &lt; #{now} "
            + "order by expire_time asc limit #{limit}")
    List<String> selectExpiredUploadIds(@Param("now") long now, @Param("limit") int limit);
}
