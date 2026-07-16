package code.dream.zchat.mapper;

import code.dream.zchat.entity.po.UserContactApply;
import code.dream.zchat.entity.res.contact.ContactApplyRes;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Param;

/**
 * <p>
 * 联系人申请 Mapper 接口
 * </p>
 *
 * @author dream
 * @since 2026-02-13
 */
public interface UserContactApplyMapper extends BaseMapper<UserContactApply> {
    IPage<ContactApplyRes> getApplyList(Page<?> page, @Param("receiveUserId") String receiveUserId);

    ContactApplyRes getContactApplyById(@Param("applyId") Integer applyId);

    Integer getUnreadCount(@Param("receiveUserId") String receiveUserId, @Param("lastOffTime") Long lastOffTime);

    @Delete("delete from user_contact_apply where contact_id = #{groupId}")
    void deleteByGroupId(String groupId);
}
