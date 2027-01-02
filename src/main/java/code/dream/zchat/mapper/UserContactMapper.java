package code.dream.zchat.mapper;

import code.dream.zchat.entity.po.UserContact;
import code.dream.zchat.entity.res.contact.UserContactRes;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;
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

    @Select("select * from user_contact where user_id = #{userId} and contact_id = #{contactId} for update")
    UserContact findByUserIdAndContactIdForUpdate(@Param("userId") String userId, @Param("contactId") String contactId);

    @Select("select * from user_contact where user_id = #{userId} and contact_id = #{groupId} "
            + "and contact_type = 1 and status = 1 for share")
    UserContact findActiveGroupMemberForShare(@Param("userId") String userId, @Param("groupId") String groupId);

    List<UserContactRes> getUserContactList(String userId, Integer contactType);

    List<UserContactRes> getBlockedUserList(String userId);

    UserContactRes getUserContact(String userId, String contactId, Integer contactType);

    List<UserContactRes> searchContact(String userId, String keywords, Integer contactType);

    List<UserContactRes> getGroupMembers(String groupId);

    List<UserContactRes> searchGroupMember(String groupId, String keywords);

    void updateUserContactStatus(String userId, String contactId, int status);

    @Select("select uc.contact_id from user_contact uc "
            + "join group_info gi on gi.group_id = uc.contact_id "
            + "where uc.user_id = #{userId} and uc.contact_type = 1 and uc.status = 1 and gi.status = 0")
    List<String> getActiveGroupIds(String userId);

    /**
     * 与该用户有关联的用户 id：好友 + 未解散群里的其他成员，用于头像/背景更新定向推送
     */
    @Select("select distinct contact_id from user_contact "
            + "where user_id = #{userId} and contact_type = 0 and status in (1, 4, 5) "
            + "union "
            + "select distinct uc2.user_id from user_contact uc1 "
            + "join user_contact uc2 on uc2.contact_id = uc1.contact_id and uc2.contact_type = 1 and uc2.status = 1 "
            + "join group_info gi on gi.group_id = uc1.contact_id and gi.status = 0 "
            + "where uc1.user_id = #{userId} and uc1.contact_type = 1 and uc1.status = 1")
    List<String> getRelatedUserIds(String userId);
}
