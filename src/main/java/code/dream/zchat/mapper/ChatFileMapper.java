package code.dream.zchat.mapper;

import code.dream.zchat.entity.po.ChatFile;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * <p>
 * 聊天文件表 Mapper 接口
 * </p>
 *
 * @author dream
 * @since 2026-03-14
 */
public interface ChatFileMapper extends BaseMapper<ChatFile> {
    /**
     * 锁定读：并发插入相同文件撞唯一键后，读取已存在记录（普通快照读在 RR 隔离级别下看不到）
     */
    @Select("select * from chat_file where file_hash = #{hash} and file_size = #{size} for update")
    ChatFile getByHashAndSizeForUpdate(@Param("hash") String hash, @Param("size") long size);

    /**
     * 查询没有任何消息/快照/朋友圈引用的孤儿文件 id
     */
    @Select("select cf.id from chat_file cf "
            + "where not exists (select 1 from chat_message cm where cm.file_id = cf.id) "
            + "and not exists (select 1 from chat_record_file crf where crf.file_id = cf.id) "
            + "and not exists (select 1 from chat_favorite_file cff where cff.file_id = cf.id) "
            + "and not exists (select 1 from moments_media mm where mm.file_id = cf.id) "
            + "and not exists (select 1 from group_file gf where gf.file_id = cf.id) "
            + "limit #{limit}")
    List<Integer> selectOrphanIds(@Param("limit") int limit);

    /**
     * 带引用复核地删除孤儿文件记录（并发产生新引用时不删除）
     */
    @Delete("delete from chat_file where id = #{id} "
            + "and not exists (select 1 from chat_message cm where cm.file_id = #{id}) "
            + "and not exists (select 1 from chat_record_file crf where crf.file_id = #{id}) "
            + "and not exists (select 1 from chat_favorite_file cff where cff.file_id = #{id}) "
            + "and not exists (select 1 from moments_media mm where mm.file_id = #{id}) "
            + "and not exists (select 1 from group_file gf where gf.file_id = #{id})")
    int deleteOrphanById(@Param("id") Integer id);
}
