package code.dream.zchat.service.impl;

import code.dream.zchat.entity.po.Group;
import code.dream.zchat.mapper.GroupMapper;
import code.dream.zchat.service.IGroupService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import org.springframework.stereotype.Service;

/**
 * <p>
 * 群组表 服务实现类
 * </p>
 *
 * @author dream
 * @since 2026-02-11
 */
@Service
public class GroupServiceImpl extends ServiceImpl<GroupMapper, Group> implements IGroupService {

}
