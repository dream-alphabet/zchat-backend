package code.dream.zchat.mapper;

import code.dream.zchat.entity.po.UserContact;
import code.dream.zchat.entity.res.contact.UserContactRes;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Select;

import java.util.List;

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

    List<UserContactRes> getUserContactList(String userId, Integer contactType);

    UserContactRes getUserContact(String userId, String contactId, Integer contactType);

    List<UserContactRes> searchContact(String userId, String keywords, Integer contactType);

    List<UserContactRes> getGroupMembers(String groupId);

    List<UserContactRes> searchGroupMember(String groupId, String keywords);

    void updateUserContactStatus(String userId, String contactId, int status);
}
