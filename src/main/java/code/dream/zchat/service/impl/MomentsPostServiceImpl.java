package code.dream.zchat.service.impl;

import cn.hutool.core.bean.BeanUtil;
import code.dream.zchat.config.AppConfigProperties;
import code.dream.zchat.entity.enums.ContactPermissionEnum;
import code.dream.zchat.entity.enums.FileTypeEnum;
import code.dream.zchat.entity.enums.UserContactStatusEnum;
import code.dream.zchat.entity.po.ChatFile;
import code.dream.zchat.entity.po.MomentsComment;
import code.dream.zchat.entity.po.MomentsLike;
import code.dream.zchat.entity.po.MomentsMedia;
import code.dream.zchat.entity.po.MomentsPost;
import code.dream.zchat.entity.po.User;
import code.dream.zchat.entity.po.UserContact;
import code.dream.zchat.entity.req.moments.PublishMomentsReq;
import code.dream.zchat.entity.req.moments.UpdateBackgroundReq;
import code.dream.zchat.entity.res.common.PageRes;
import code.dream.zchat.entity.res.moments.MomentsCommentRes;
import code.dream.zchat.entity.res.moments.MomentsPostRes;
import code.dream.zchat.entity.res.moments.MomentsTimelineRes;
import code.dream.zchat.exception.AppException;
import code.dream.zchat.mapper.ChatFileMapper;
import code.dream.zchat.mapper.MomentsCommentMapper;
import code.dream.zchat.mapper.MomentsLikeMapper;
import code.dream.zchat.mapper.MomentsMediaMapper;
import code.dream.zchat.mapper.MomentsPostMapper;
import code.dream.zchat.mapper.UserContactMapper;
import code.dream.zchat.mapper.UserMapper;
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
import java.util.Map;
import java.util.stream.Collectors;

import static code.dream.zchat.constants.Constants.MOMENTS_BACKGROUND_FOLDER;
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
    private final MomentsLikeMapper momentsLikeMapper;
    private final MomentsCommentMapper momentsCommentMapper;
    private final UserMapper userMapper;
    private final UserContactMapper userContactMapper;
    private final AppConfigProperties appConfigProperties;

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
                    FileTools.saveFile(file, chatFile.getId(), appConfigProperties.getFileFolder() + "/" + MOMENTS_FOLDER);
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
        // 仅聊天是单向的：好友设置了我为仅聊天（好友不让我看他的朋友圈），时间线里不显示他的动态；
        // 我设置好友仅聊天只影响对方看我的，不影响我看对方的
        List<UserContact> friends = userContactMapper.selectList(
                new LambdaQueryWrapper<UserContact>()
                        .eq(UserContact::getUserId, currentUserId)
                        .eq(UserContact::getContactType, 0)
                        .eq(UserContact::getStatus, 1)
        );
        List<String> userIds = new ArrayList<>();
        for (UserContact friend : friends) {
            // 对方是否允许我看他的朋友圈（对方设置了我仅聊天则不显示）
            UserContact reverse = userContactMapper.findByUserIdAndContactId(friend.getContactId(), currentUserId);
            if (reverse != null && ContactPermissionEnum.ONLY_CHAT.getPermission().equals(reverse.getPermission())) {
                continue;
            }
            userIds.add(friend.getContactId());
        }
        userIds.add(currentUserId); // 包含自己

        // SQL层已做可见性过滤，直接用标准分页
        int offset = (page - 1) * pageSize;
        List<MomentsTimelineRes> postList = baseMapper.getTimeline(userIds, currentUserId, offset, pageSize);

        // 查询总数（同样条件）
        long total = baseMapper.getTimelineCount(userIds, currentUserId);
        long pages = (total + pageSize - 1) / pageSize;

        // 为每条动态加载媒体、点赞、评论
        for (MomentsTimelineRes post : postList) {
            fillPostDetails(post, currentUserId);
        }

        PageRes<MomentsTimelineRes> res = new PageRes<>();
        res.setList(postList);
        res.setTotal((int) total);
        res.setPages((int) pages);
        return res;
    }

    @Override
    public PageRes<MomentsTimelineRes> getUserTimeline(String targetUserId, int page, int pageSize) {
        User currUser = UserContextUtils.getUser();
        String currentUserId = currUser.getUserId();

        // 查看自己的朋友圈，或查看好友的朋友圈（微信逻辑：仅好友可见）
        if (!currentUserId.equals(targetUserId)) {
            UserContact contact = userContactMapper.findByUserIdAndContactId(currentUserId, targetUserId);
            if (contact == null || !UserContactStatusEnum.FRIEND.getStatus().equals(contact.getStatus())) {
                // 不是好友，返回空列表
                return emptyTimeline();
            }
            // 仅聊天是单向的：对方设置了我为仅聊天，我不能查看对方的朋友圈
            UserContact reverse = userContactMapper.findByUserIdAndContactId(targetUserId, currentUserId);
            if (reverse != null && ContactPermissionEnum.ONLY_CHAT.getPermission().equals(reverse.getPermission())) {
                return emptyTimeline();
            }
        }

        int offset = (page - 1) * pageSize;
        List<MomentsTimelineRes> postList = baseMapper.getUserTimeline(targetUserId, currentUserId, offset, pageSize);
        long total = baseMapper.getUserTimelineCount(targetUserId, currentUserId);
        long pages = (total + pageSize - 1) / pageSize;

        for (MomentsTimelineRes post : postList) {
            fillPostDetails(post, currentUserId);
        }

        PageRes<MomentsTimelineRes> res = new PageRes<>();
        res.setList(postList);
        res.setTotal((int) total);
        res.setPages((int) pages);
        return res;
    }

    @Override
    public void updateBackground(UpdateBackgroundReq req) {
        User currUser = UserContextUtils.getUser();
        String userId = currUser.getUserId();
        // 保存背景图片（转jpg，按userId命名）
        FileTools.saveAvatar(req.getBackground(), userId, appConfigProperties.getFileFolder() + "/" + MOMENTS_BACKGROUND_FOLDER);
    }

    /**
     * 返回空时间线
     */
    private PageRes<MomentsTimelineRes> emptyTimeline() {
        PageRes<MomentsTimelineRes> res = new PageRes<>();
        res.setList(List.of());
        res.setTotal(0);
        res.setPages(0);
        return res;
    }

    /**
     * 填充动态详情：媒体、点赞、评论
     */
    private void fillPostDetails(MomentsTimelineRes post, String currentUserId) {
        Integer postId = post.getPostId();

        // 加载媒体列表
        List<MomentsMedia> mediaList = momentsMediaMapper.selectList(
                new LambdaQueryWrapper<MomentsMedia>()
                        .eq(MomentsMedia::getPostId, postId)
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

        // 加载点赞列表
        List<MomentsLike> likes = momentsLikeMapper.selectList(
                new LambdaQueryWrapper<MomentsLike>()
                        .eq(MomentsLike::getPostId, postId)
        );
        List<String> likeUserIds = likes.stream()
                .map(MomentsLike::getUserId)
                .collect(Collectors.toList());
        Map<String, String> userNicknameMap = getUserNicknameMap(likeUserIds);
        List<MomentsTimelineRes.MomentsLikeRes> likeResList = new ArrayList<>();
        boolean likedByCurrentUser = false;
        for (MomentsLike like : likes) {
            MomentsTimelineRes.MomentsLikeRes likeRes = new MomentsTimelineRes.MomentsLikeRes();
            likeRes.setUserId(like.getUserId());
            likeRes.setNickname(userNicknameMap.getOrDefault(like.getUserId(), "未知用户"));
            likeResList.add(likeRes);
            if (like.getUserId().equals(currentUserId)) {
                likedByCurrentUser = true;
            }
        }
        post.setLikeList(likeResList);
        post.setLiked(likedByCurrentUser);

        // 加载评论列表
        List<MomentsComment> comments = momentsCommentMapper.selectList(
                new LambdaQueryWrapper<MomentsComment>()
                        .eq(MomentsComment::getPostId, postId)
                        .eq(MomentsComment::getStatus, 0)
                        .orderByAsc(MomentsComment::getCreateTime)
        );
        List<MomentsCommentRes> commentResList = buildCommentList(comments);
        post.setCommentList(commentResList);
    }

    /**
     * 批量获取用户昵称Map
     */
    private Map<String, String> getUserNicknameMap(List<String> userIds) {
        if (userIds == null || userIds.isEmpty()) {
            return Map.of();
        }
        List<User> users = userMapper.selectByIds(userIds);
        return users.stream()
                .collect(Collectors.toMap(User::getUserId, User::getNickname, (a, b) -> a));
    }

    /**
     * 构建评论列表（扁平化，包含子评论）
     */
    private List<MomentsCommentRes> buildCommentList(List<MomentsComment> comments) {
        if (comments == null || comments.isEmpty()) {
            return List.of();
        }
        // 收集所有需要查询的用户ID
        List<String> userIds = comments.stream()
                .map(MomentsComment::getUserId)
                .distinct()
                .collect(Collectors.toList());
        List<String> replyToUserIds = comments.stream()
                .map(MomentsComment::getReplyToUserId)
                .filter(id -> id != null && !id.isEmpty())
                .distinct()
                .toList();
        userIds.addAll(replyToUserIds);
        Map<String, String> nicknameMap = getUserNicknameMap(userIds);

        List<MomentsCommentRes> result = new ArrayList<>();
        for (MomentsComment comment : comments) {
            MomentsCommentRes res = new MomentsCommentRes();
            res.setId(comment.getId());
            res.setPostId(comment.getPostId());
            res.setUserId(comment.getUserId());
            res.setNickname(nicknameMap.getOrDefault(comment.getUserId(), "未知用户"));
            res.setParentId(comment.getParentId());
            res.setReplyToUserId(comment.getReplyToUserId());
            res.setReplyToNickname(
                    comment.getReplyToUserId() != null
                            ? nicknameMap.getOrDefault(comment.getReplyToUserId(), "未知用户")
                            : null
            );
            res.setContent(comment.getContent());
            res.setCreateTime(comment.getCreateTime());
            result.add(res);
        }
        return result;
    }
}
