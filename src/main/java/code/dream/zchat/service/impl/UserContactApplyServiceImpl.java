package code.dream.zchat.service.impl;

import cn.hutool.core.bean.BeanUtil;
import code.dream.zchat.entity.enums.UserContactTypeEnum;
import code.dream.zchat.entity.po.User;
import code.dream.zchat.entity.po.UserContactApply;
import code.dream.zchat.entity.req.contact.ApplyListReq;
import code.dream.zchat.entity.res.common.PageRes;
import code.dream.zchat.entity.res.contact.ContactApplyRes;
import code.dream.zchat.exception.AppException;
import code.dream.zchat.mapper.UserContactApplyMapper;
import code.dream.zchat.mapper.UserMapper;
import code.dream.zchat.service.IUserContactApplyService;
import code.dream.zchat.utils.UserContextUtils;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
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
    private final UserMapper userMapper;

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
        // 分页条件
        Page<UserContactApply> contactApplyPage = new Page<>(page, pageSize);
        // 查询条件
        LambdaQueryWrapper<UserContactApply> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(UserContactApply::getReceiveUserId, currUser.getUserId());
        wrapper.eq(UserContactApply::getContactType, contactType);
        wrapper.orderByDesc(UserContactApply::getApplyTime);
        Page<UserContactApply> result = page(contactApplyPage, wrapper);
        PageRes<ContactApplyRes> pageRes = new PageRes<>();
        pageRes.setPages(result.getPages());
        pageRes.setTotal(result.getTotal());
        pageRes.setList(result.getRecords().stream().map(item -> {
            ContactApplyRes contactApplyRes = BeanUtil.toBean(item, ContactApplyRes.class);
            User user = userMapper.selectById(item.getApplyUserId());
            if (user != null) {
                contactApplyRes.setContactName(user.getNickname());
            }
            return contactApplyRes;
        }).toList());
        return pageRes;
    }
}
