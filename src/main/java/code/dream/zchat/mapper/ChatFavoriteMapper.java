package code.dream.zchat.mapper;

import code.dream.zchat.entity.po.ChatFavorite;
import code.dream.zchat.entity.res.chat.ChatFavoriteRes;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.Collection;
import java.util.List;

public interface ChatFavoriteMapper extends BaseMapper<ChatFavorite> {
    IPage<ChatFavoriteRes> selectFavoritePage(IPage<ChatFavoriteRes> page, @Param("userId") String userId);

    @Select("<script>select message_id from chat_favorite where user_id = #{userId} and message_id in "
            + "<foreach collection='messageIds' item='id' open='(' separator=',' close=')'>#{id}</foreach></script>")
    List<Long> selectMessageIdsByUser(@Param("userId") String userId,
                                      @Param("messageIds") Collection<Long> messageIds);

    @Insert("<script>insert ignore into chat_favorite_file(favorite_id, file_id) values "
            + "<foreach collection='fileIds' item='fileId' separator=','>(#{favoriteId}, #{fileId})</foreach></script>")
    void insertFiles(@Param("favoriteId") Long favoriteId, @Param("fileIds") Collection<Integer> fileIds);

    @Delete("delete from chat_favorite where id = #{id} and user_id = #{userId}")
    int deleteByIdAndUser(@Param("id") Long id, @Param("userId") String userId);

    @Delete("delete from chat_favorite_file where favorite_id = #{favoriteId}")
    void deleteFilesByFavoriteId(@Param("favoriteId") Long favoriteId);

    /**
     * 收藏快照中的文件判权：原消息撤回后收藏失效，不再放行
     */
    @Select("select count(*) from chat_favorite_file cff "
            + "join chat_favorite f on f.id = cff.favorite_id "
            + "left join chat_message cm on cm.message_id = f.message_id "
            + "where cff.file_id = #{fileId} and f.user_id = #{userId} "
            + "and (cm.status is null or cm.status != 2)")
    int countFileAccess(@Param("fileId") Integer fileId, @Param("userId") String userId);
}
