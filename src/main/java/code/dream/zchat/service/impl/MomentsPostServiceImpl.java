package code.dream.zchat.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.json.JSONUtil;
import code.dream.zchat.config.AppConfig;
import code.dream.zchat.entity.enums.FileTypeEnum;
import code.dream.zchat.entity.po.ChatFile;
import code.dream.zchat.entity.po.MomentsMedia;
import code.dream.zchat.entity.po.MomentsPost;
import code.dream.zchat.entity.po.User;
import code.dream.zchat.entity.po.UserContact;
import code.dream.zchat.entity.req.moments.PublishMomentsReq;
import code.dream.zchat.entity.res.common.PageRes;
import code.dream.zchat.entity.res.moments.MomentsPostRes;
import code.dream.zchat.entity.res.moments.MomentsTimelineRes;
import code.dream.zchat.exception.AppException;
import code.dream.zchat.mapper.ChatFileMapper;
import code.dream.zchat.mapper.MomentsMediaMapper;
import code.dream.zchat.mapper.MomentsPostMapper;
import code.dream.zchat.mapper.UserContactMapper;
import code.dream.zchat.service.IMomentsPostService;
import code.dream.zchat.utils.FileTools;
import code.dream.zchat.utils.StringTools;
import code.dream.zchat.utils.UserContextUtils;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import static code.dream.zchat.constants.Constants.MOMENTS_FOLDER;

/**
 * <p>
 * 朋友圈动态表 服务实现类
 * </p>
 *
 * @author dream
 * @since 2026-08-11
 */
@Service
@RequiredArgsConstructor
public class MomentsPostServiceImpl extends ServiceImpl<MomentsPostMapper, MomentsPost> implements IMomentsPostService {
    private final ChatFileMapper chatFileMapper;
    private final MomentsMediaMapper momentsMediaMapper;
    private final UserContactMapper userContactMapper;
    private final AppConfig appConfig;

    @Override
    @Transactional
    public MomentsPostRes publish(PublishMomentsReq req) {
        User currUser = UserContextUtils.getUser();
        String userId = currUser.getUserId();
        String content = req.getContent();
        List<MultipartFile> files = req.getFiles();

        // 文字内容和图片不能同时为空
        if (StringTools.isEmpty(content) && (files == null || files.isEmpty())) {
            throw new AppException("内容不能为空");
        }

        // 插入动态
        MomentsPost post = new MomentsPost();
        post.setUserId(userId);
        post.setContent(content);
        post.setVisibleType(req.getVisibleType());
        post.setVisibleUsers(req.getVisibleUsers());
        baseMapper.insert(post);

        // 处理媒体文件
        List<MomentsMedia> mediaList = new ArrayList<>();
        if (files != null && !files.isEmpty()) {
            for (int i = 0; i < files.size(); i++) {
                MultipartFile file = files.get(i);
                if (file == null || file.isEmpty()) {
                    throw new AppException("文件为空");
                }
                // 校验文件类型（仅支持图片和视频）
                String filename = file.getOriginalFilename();
                if (filename == null) {
                    throw new AppException("文件名为空");
                }
                FileTypeEnum fileType = FileTypeEnum.getByExt(filename);
                if (fileType == FileTypeEnum.FILE) {
                    throw new AppException("不支持的文件类型");
                }
                // 校验文件大小
                FileTools.validateFileSize(fileType, file.getSize());
                // 计算文件哈希并去重
                String fileHash = FileTools.getFileHash(file);
                long fileSize = file.getSize();
                ChatFile chatFile = chatFileMapper.getByHashAndSize(fileHash, fileSize);
                if (chatFile == null) {
                    chatFile = new ChatFile();
                    chatFile.setFileHash(fileHash);
                    chatFile.setFileSize(fileSize);
                    chatFile.setFileType(fileType.getType());
                    chatFileMapper.insert(chatFile);
                    // 保存文件到磁盘
                    FileTools.saveFile(file, chatFile.getId(), appConfig.getFileFolder() + "/" + MOMENTS_FOLDER);
                }

                // 插入媒体记录
                MomentsMedia media = new MomentsMedia();
                media.setPostId(post.getId());
                media.setUserId(userId);
                media.setMediaType(fileType == FileTypeEnum.IMAGE ? 1 : 2);
                media.setFileId(chatFile.getId());
                media.setFileName(filename);
                media.setSortOrder(i);
                momentsMediaMapper.insert(media);
                mediaList.add(media);
            }
        }

        // 组装响应
        MomentsPostRes res = BeanUtil.copyProperties(post, MomentsPostRes.class);
        List<MomentsPostRes.MomentsMediaRes> mediaResList = new ArrayList<>();
        for (MomentsMedia media : mediaList) {
            MomentsPostRes.MomentsMediaRes mediaRes = new MomentsPostRes.MomentsMediaRes();
            mediaRes.setMediaType(media.getMediaType());
            mediaRes.setFileId(media.getFileId());
            mediaRes.setFileName(media.getFileName());
            mediaRes.setSortOrder(media.getSortOrder());
            mediaResList.add(mediaRes);
        }
        res.setMediaList(mediaResList);
        return res;
    }

    @Override
    public PageRes<MomentsTimelineRes> getTimeline(int page, int pageSize) {
        User currUser = UserContextUtils.getUser();
        String currentUserId = currUser.getUserId();

        // 获取好友列表（user_contact中status=1且contact_type=0）
        List<UserContact> friends = userContactMapper.selectList(
                new LambdaQueryWrapper<UserContact>()
                        .eq(UserContact::getUserId, currentUserId)
                        .eq(UserContact::getContactType, 0)
                        .eq(UserContact::getStatus, 1)
        );
        List<String> userIds = friends.stream()
                .map(UserContact::getContactId)
                .collect(Collectors.toList());
        userIds.add(currentUserId); // 包含自己

        // 多查一些补偿可见性过滤
        int queryLimit = pageSize * 2;
        int offset = (page - 1) * pageSize;
        List<MomentsTimelineRes> rawList = baseMapper.getTimeline(userIds, offset, queryLimit);

        // 可见性过滤
        List<MomentsTimelineRes> filteredList = new ArrayList<>();
        for (MomentsTimelineRes post : rawList) {
            if (isVisible(post, currentUserId)) {
                // 加载该动态的媒体列表
                List<MomentsMedia> mediaList = momentsMediaMapper.selectList(
                        new LambdaQueryWrapper<MomentsMedia>()
                                .eq(MomentsMedia::getPostId, post.getPostId())
                                .orderByAsc(MomentsMedia::getSortOrder)
                );
                List<MomentsTimelineRes.MomentsMediaRes> mediaResList = new ArrayList<>();
                for (MomentsMedia media : mediaList) {
                    MomentsTimelineRes.MomentsMediaRes m = new MomentsTimelineRes.MomentsMediaRes();
                    m.setMediaType(media.getMediaType());
                    m.setFileId(media.getFileId());
                    m.setFileName(media.getFileName());
                    m.setSortOrder(media.getSortOrder());
                    mediaResList.add(m);
                }
                post.setMediaList(mediaResList);
                filteredList.add(post);
            }
        }

        // 分页截取
        int total = filteredList.size();
        int start = 0;
        int end = Math.min(pageSize, total);
        List<MomentsTimelineRes> pageList = filteredList.subList(start, end);
        long pages = (total + pageSize - 1) / pageSize;

        PageRes<MomentsTimelineRes> res = new PageRes<>();
        res.setList(pageList);
        res.setTotal(total);
        res.setPages(pages);
        return res;
    }

    /**
     * 判断当前用户是否可以看到该动态
     */
    private boolean isVisible(MomentsTimelineRes post, String currentUserId) {
        // 自己的动态，可见类型不影响
        if (currentUserId.equals(post.getUserId())) {
            return true;
        }
        Integer visibleType = post.getVisibleType();
        // 公开 → 所有人可见
        if (visibleType == 0) {
            return true;
        }
        // 私密 → 仅自己可见
        if (visibleType == 1) {
            return false;
        }
        // visible_type=2(部分可见) 或 3(不给谁看)
        String visibleUsers = post.getVisibleUsers();
        if (visibleUsers == null || visibleUsers.isBlank()) {
            return visibleType != 2; // 部分可见但没指定 → 不可见；不给谁看但没指定 → 可见
        }
        List<String> userIdList = JSONUtil.toList(visibleUsers, String.class);
        boolean inList = userIdList.contains(currentUserId);
        // 部分可见：在列表中才可见；不给谁看：不在列表中才可见
        return (visibleType == 2) == inList;
    }
}
