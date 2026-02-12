package code.dream.zchat.mapper;

import code.dream.zchat.entity.po.UserContact;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Select;

/**
 * <p>
 * 联系人 Mapper 接口
 * </p>
 *
 * @author dream
 * @since 2026-02-11
 */
public interface UserContactMapper extends BaseMapper<UserContact> {
    @Select("select * from user_contact where user_id = #{userId} and contact_id = #{contactId}")
    UserContact findByUserIdAndContactId(String userId, String contactId);
}
