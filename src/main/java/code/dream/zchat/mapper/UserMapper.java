package code.dream.zchat.mapper;

import code.dream.zchat.entity.po.User;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Select;

/**
 * <p>
 * 用户表 Mapper 接口
 * </p>
 *
 * @author dream
 * @since 2026-01-06
 */
public interface UserMapper extends BaseMapper<User> {
    @Select("select * from user where email = #{keyword} or user_id = #{keyword}")
    User findByEmailOrUserId(String keyword);
}
