package code.dream.zchat.service.impl;

import code.dream.zchat.entity.enums.UserContactTypeEnum;
import code.dream.zchat.entity.po.User;
import code.dream.zchat.entity.po.UserContactApply;
import code.dream.zchat.entity.req.contact.ApplyListReq;
import code.dream.zchat.entity.res.common.PageRes;
import code.dream.zchat.entity.res.contact.ContactApplyRes;
import code.dream.zchat.exception.AppException;
import code.dream.zchat.mapper.UserContactApplyMapper;
import code.dream.zchat.service.IUserContactApplyService;
import code.dream.zchat.utils.UserContextUtils;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * <p>
 * 联系人申请 服务实现类
 * </p>
 *
 * @author dream
 * @since 2026-02-13
 */
@Service
@RequiredArgsConstructor
public class UserContactApplyServiceImpl extends ServiceImpl<UserContactApplyMapper, UserContactApply> implements IUserContactApplyService {
    private final UserContactApplyMapper userContactApplyMapper;

    @Override
    public PageRes<ContactApplyRes> getApplyList(ApplyListReq applyListReq) {
        Integer contactType = applyListReq.getContactType();
        // 校验联系人类型
        UserContactTypeEnum contactTypeEnum = UserContactTypeEnum.getByType(contactType);
        if (contactTypeEnum == null) {
            throw new AppException("联系人类型无效");
        }
        // 当前用户信息
        User currUser = UserContextUtils.getUser();
        Integer page = applyListReq.getPage();
        Integer pageSize = applyListReq.getPageSize();
        // 创建分页对象
        Page<ContactApplyRes> pageParam = new Page<>(page, pageSize);
        // 调用自定义查询
        IPage<ContactApplyRes> result = userContactApplyMapper.getApplyList(pageParam, currUser.getUserId(), contactType);
        // 转换为自定义分页响应
        return PageRes.fromPage(result);
    }
}
