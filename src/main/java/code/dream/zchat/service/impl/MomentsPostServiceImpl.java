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
import code.dream.zchat.entity.res.moments.MomentsPostCountRes;
import code.dream.zchat.entity.res.moments.MomentsPostRes;
import code.dream.zchat.entity.res.moments.MomentsTimelineRes;
import code.dream.zchat.exception.AppException;
import code.dream.zchat.controller.FileController;
import code.dream.zchat.mapper.MomentsCommentMapper;
import code.dream.zchat.mapper.MomentsLikeMapper;
import code.dream.zchat.mapper.MomentsMediaMapper;
import code.dream.zchat.mapper.MomentsPostMapper;
import code.dream.zchat.mapper.UserContactMapper;
import code.dream.zchat.mapper.UserMapper;
import code.dream.zchat.service.ChatFileService;
import code.dream.zchat.service.IMomentsPostService;
import code.dream.zchat.utils.FileTools;
import code.dream.zchat.utils.RedisUtils;
import code.dream.zchat.utils.StringTools;
import code.dream.zchat.utils.TransactionUtils;
import code.dream.zchat.utils.UserContextUtils;
import code.dream.zchat.websocket.utils.ChannelContextUtils;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static code.dream.zchat.constants.Constants.MOMENTS_BACKGROUND_FOLDER;
import static code.dream.zchat.constants.Constants.MOMENTS_FOLDER;
import static code.dream.zchat.constants.Constants.UPLOAD_QUOTA_BYTES_PER_MINUTE;
import static code.dream.zchat.constants.Constants.UPLOAD_QUOTA_KEY_PREFIX;
import static code.dream.zchat.constants.Constants.UPLOAD_QUOTA_WINDOW_SECONDS;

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
    private final ChatFileService chatFileService;
    private final MomentsMediaMapper momentsMediaMapper;
    private final MomentsLikeMapper momentsLikeMapper;
    private final MomentsCommentMapper momentsCommentMapper;
    private final UserMapper userMapper;
    private final UserContactMapper userContactMapper;
    private final AppConfigProperties appConfigProperties;
    private final ChannelContextUtils channelContextUtils;
    private final TransactionTemplate transactionTemplate;
    private final RedisUtils redisUtils;

    // 时间线每条动态最多返回的点赞/评论数，超出部分不随列表一次性下发
    private static final int TIMELINE_LIKE_LIMIT = 200;
    private static final int TIMELINE_COMMENT_LIMIT = 50;
    private static final int MOMENTS_VIDEO_MAX_DURATION_SECONDS = 60;

    @Override
    public MomentsPostRes publish(PublishMomentsReq req) {
        User currUser = UserContextUtils.getUser();
        String userId = currUser.getUserId();
        String content = req.getContent();
        List<MultipartFile> files = req.getFiles();

        // 文字内容和图片不能同时为空
        if (StringTools.isEmpty(content) && (files == null || files.isEmpty())) {
            throw new AppException("内容不能为空");
        }

        // 可见用户校验先于图片落盘，非法请求不写临时文件
        Integer visibleType = req.getVisibleType() == null ? 0 : req.getVisibleType();
        String visibleUsers = resolveVisibleUsers(req, visibleType, userId);
        // 先完成全部文件校验再扣上传配额，避免被拒绝的请求吃掉额度；校验得到的类型直接复用到落盘
        record ValidatedFile(MultipartFile file, FileTypeEnum fileType) {
        }
        List<ValidatedFile> validatedFiles = new ArrayList<>();
        long uploadBytes = 0;
        int videoCount = 0;
        if (files != null) {
            for (MultipartFile file : files) {
                if (file == null || file.isEmpty()) {
                    throw new AppException("文件为空");
                }
                if (file.getOriginalFilename() == null) {
                    throw new AppException("文件名为空");
                }
                String filename = FileTools.sanitizeFileName(file.getOriginalFilename(), 200);
                FileTypeEnum fileType = FileTypeEnum.getByExt(filename);
                if (fileType == FileTypeEnum.FILE) {
                    throw new AppException("不支持的文件类型");
                }
                if (fileType == FileTypeEnum.VIDEO) {
                    videoCount++;
                }
                FileTools.validateFileSize(fileType, file.getSize());
                if (fileType == FileTypeEnum.IMAGE) {
                    FileTools.validateImageDimensions(file);
                }
                validatedFiles.add(new ValidatedFile(file, fileType));
                uploadBytes += file.getSize();
            }
        }
        // 一条朋友圈只能是 9 张以内的图片或单个视频，不能混发
        if (videoCount > 1) {
            throw new AppException("只能上传一个视频");
        }
        if (videoCount == 1 && validatedFiles.size() > 1) {
            throw new AppException("图片和视频不能同时发布");
        }
        // 写任何临时文件前先预扣配额，事务回滚或落盘失败时退回
        String quotaKey = UPLOAD_QUOTA_KEY_PREFIX + userId;
        String quotaReservation = quotaKey + ":refund:" + java.util.UUID.randomUUID();
        boolean quotaReserved = false;
        boolean committed = false;
        if (uploadBytes > 0) {
            if (!redisUtils.tryAddQuota(quotaKey, quotaReservation, uploadBytes,
                    UPLOAD_QUOTA_BYTES_PER_MINUTE, UPLOAD_QUOTA_WINDOW_SECONDS)) {
                throw new AppException("上传内容过多，请稍后再试");
            }
            quotaReserved = true;
        }
        // 大文件在事务外落临时文件并算哈希，避免磁盘 IO 占用数据库连接
        List<ChatFileService.PreparedFile> preparedFiles = new ArrayList<>();
        try {
            for (ValidatedFile validatedFile : validatedFiles) {
                preparedFiles.add(chatFileService.prepare(validatedFile.file(), validatedFile.fileType(),
                        MOMENTS_FOLDER));
            }
            for (ChatFileService.PreparedFile preparedFile : preparedFiles) {
                if (preparedFile.fileType() == FileTypeEnum.VIDEO) {
                    FileTools.validateVideoDuration(preparedFile.tempPath(),
                            MOMENTS_VIDEO_MAX_DURATION_SECONDS);
                }
            }
            MomentsPostRes result = transactionTemplate.execute(status ->
                    doPublish(userId, content, visibleType, visibleUsers, preparedFiles));
            committed = true;
            return result;
        } finally {
            for (ChatFileService.PreparedFile preparedFile : preparedFiles) {
                chatFileService.discard(preparedFile);
            }
            if (quotaReserved && !committed) {
                redisUtils.refundQuota(quotaKey, quotaReservation, uploadBytes);
            }
        }
    }

    // 校验并解析 visibleUsers，避免在事务或文件预处理之后才发现参数非法
    private String resolveVisibleUsers(PublishMomentsReq req, Integer visibleType, String userId) {
        String visibleUsers = null;
        if (req.getVisibleUsers() != null && req.getVisibleUsers().length() > 20000) {
            throw new AppException("可见用户列表过长");
        }
        if (visibleType == 2 || visibleType == 3) {
            visibleUsers = req.getVisibleUsers();
            if (StringTools.isEmpty(visibleUsers) || visibleUsers.length() > 20000) {
                throw new AppException("可见用户列表无效");
            }
            java.util.List<String> ids;
            try {
                ids = cn.hutool.json.JSONUtil.parseArray(visibleUsers).toList(String.class);
            } catch (Exception e) {
                throw new AppException("可见用户列表无效");
            }
            if (ids.size() > 1000) {
                throw new AppException("可见用户列表过长");
            }
            if (ids.contains(userId)) {
                throw new AppException("可见用户不能包含自己");
            }
            if (!ids.isEmpty()) {
                long count = userMapper.selectCount(
                        new LambdaQueryWrapper<User>().in(User::getUserId, ids));
                if (count != ids.stream().distinct().count()) {
                    throw new AppException("可见用户不存在");
                }
            }
        }
        return visibleUsers;
    }

    private MomentsPostRes doPublish(String userId, String content, Integer visibleType,
                                     String visibleUsers, List<ChatFileService.PreparedFile> preparedFiles) {
        // 插入动态
        MomentsPost post = new MomentsPost();
        post.setUserId(userId);
        post.setContent(content);
        post.setVisibleType(visibleType);
        post.setVisibleUsers(visibleUsers);
        post.setCreateTime(LocalDateTime.now());
        baseMapper.insert(post);

        // 处理媒体文件
        List<MomentsMedia> mediaList = new ArrayList<>();
        for (int i = 0; i < preparedFiles.size(); i++) {
            ChatFileService.PreparedFile preparedFile = preparedFiles.get(i);
            String filename = FileTools.sanitizeFileName(preparedFile.originalFilename(), 200);
            // 去重并落盘（回滚时自动删除新文件）
            ChatFile chatFile = chatFileService.savePrepared(preparedFile);

            // 插入媒体记录
            MomentsMedia media = new MomentsMedia();
            media.setPostId(post.getId());
            media.setUserId(userId);
            media.setMediaType(preparedFile.fileType() == FileTypeEnum.IMAGE ? 1 : 2);
            media.setFileId(chatFile.getId());
            media.setFileName(filename);
            media.setSortOrder(i);
            momentsMediaMapper.insert(media);
            mediaList.add(media);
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

        // 好友与权限过滤在 SQL 内完成（见 MomentsPostMapper.getTimeline），避免好友数过多时 IN 参数膨胀或截断
        // SQL层已做可见性过滤；多取一条判断是否还有下一页，避免每页都做带 JSON 条件的全量 COUNT
        long offset = (long) (page - 1) * pageSize;
        List<MomentsTimelineRes> fetched = baseMapper.getTimeline(currentUserId, offset, pageSize + 1);
        boolean hasMore = fetched != null && fetched.size() > pageSize;
        List<MomentsTimelineRes> postList = trimTimelinePage(fetched, pageSize);

        // 为每条动态批量加载媒体、点赞、评论
        fillPostDetailsBatch(postList, currentUserId);
        return buildTimelinePage(postList, page, hasMore);
    }

    private List<MomentsTimelineRes> trimTimelinePage(List<MomentsTimelineRes> fetched, int pageSize) {
        if (fetched == null || fetched.isEmpty()) {
            return List.of();
        }
        if (fetched.size() <= pageSize) {
            return fetched;
        }
        return new ArrayList<>(fetched.subList(0, pageSize));
    }

    // 时间线不再精确统计总数；pages 只为兼容旧客户端的是否还有下一页判断
    private PageRes<MomentsTimelineRes> buildTimelinePage(List<MomentsTimelineRes> postList, int page, boolean hasMore) {
        PageRes<MomentsTimelineRes> res = new PageRes<>();
        res.setList(postList);
        res.setHasMore(hasMore);
        res.setPages(hasMore ? (long) page + 1 : page);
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

        long offset = (long) (page - 1) * pageSize;
        List<MomentsTimelineRes> fetched =
                baseMapper.getUserTimeline(targetUserId, currentUserId, offset, pageSize + 1);
        boolean hasMore = fetched != null && fetched.size() > pageSize;
        List<MomentsTimelineRes> postList = trimTimelinePage(fetched, pageSize);

        fillPostDetailsBatch(postList, currentUserId);
        return buildTimelinePage(postList, page, hasMore);
    }

    @Override
    public void updateBackground(UpdateBackgroundReq req) {
        User currUser = UserContextUtils.getUser();
        String userId = currUser.getUserId();
        // 保存背景图片（转jpg，按userId命名）
        FileTools.saveAvatar(req.getBackground(), userId, appConfigProperties.getFileFolder() + "/" + MOMENTS_BACKGROUND_FOLDER);
        channelContextUtils.broadcastProfileUpdate(userId);
    }

    @Override
    @Transactional
    public void deletePost(Integer postId, String userId) {
        MomentsPost post = baseMapper.selectByIdForUpdate(postId);
        if (post == null || !Integer.valueOf(0).equals(post.getStatus())) {
            throw new AppException("动态不存在");
        }
        if (!post.getUserId().equals(userId)) {
            throw new AppException("无权限删除此动态");
        }
        List<MomentsMedia> mediaList = momentsMediaMapper.selectList(
                new LambdaQueryWrapper<MomentsMedia>().eq(MomentsMedia::getPostId, postId));
        post.setStatus(-1);
        baseMapper.updateById(post);
        momentsMediaMapper.delete(new LambdaQueryWrapper<MomentsMedia>().eq(MomentsMedia::getPostId, postId));
        momentsLikeMapper.delete(new LambdaQueryWrapper<MomentsLike>().eq(MomentsLike::getPostId, postId));
        momentsCommentMapper.update(null, new LambdaUpdateWrapper<MomentsComment>()
                .eq(MomentsComment::getPostId, postId)
                .eq(MomentsComment::getStatus, 0)
                .set(MomentsComment::getStatus, -1));
        if (mediaList != null && !mediaList.isEmpty()) {
            List<Integer> fileIds = mediaList.stream().map(MomentsMedia::getFileId).toList();
            TransactionUtils.afterCommit(() -> fileIds.forEach(FileController::evictFile));
        }
    }

    /**
     * 返回空时间线
     */
    private PageRes<MomentsTimelineRes> emptyTimeline() {
        PageRes<MomentsTimelineRes> res = new PageRes<>();
        res.setList(List.of());
        res.setTotal(0);
        res.setPages(0);
        res.setHasMore(false);
        return res;
    }

    /**
     * 批量填充动态详情：媒体、点赞、评论（批量 IN 查询 + 窗口函数/计数，避免 N+1 与整表搬运）
     */
    private void fillPostDetailsBatch(List<MomentsTimelineRes> posts, String currentUserId) {
        if (posts == null || posts.isEmpty()) {
            return;
        }
        List<Integer> postIds = posts.stream().map(MomentsTimelineRes::getPostId).toList();
        Map<Integer, List<MomentsMedia>> mediaByPost = momentsMediaMapper.selectList(
                new LambdaQueryWrapper<MomentsMedia>()
                        .in(MomentsMedia::getPostId, postIds)
                        .orderByAsc(MomentsMedia::getSortOrder)
        ).stream().collect(Collectors.groupingBy(MomentsMedia::getPostId));
        List<MomentsLike> allLikes = momentsLikeMapper.selectTimelineLikes(postIds, TIMELINE_LIKE_LIMIT);
        List<MomentsComment> allComments = momentsCommentMapper.selectTimelineComments(postIds, TIMELINE_COMMENT_LIMIT);
        Map<Integer, List<MomentsLike>> likesByPost = allLikes.stream()
                .collect(Collectors.groupingBy(MomentsLike::getPostId));
        Map<Integer, List<MomentsComment>> commentsByPost = allComments.stream()
                .collect(Collectors.groupingBy(MomentsComment::getPostId));
        Map<Integer, Long> likeCountMap = toCountMap(momentsLikeMapper.countByPostIds(postIds));
        Map<Integer, Long> commentCountMap = toCountMap(momentsCommentMapper.countByPostIds(postIds));
        // 一次查出当前用户在本页动态里点赞过的动态
        List<MomentsLike> myLikes = momentsLikeMapper.selectList(
                new LambdaQueryWrapper<MomentsLike>()
                        .in(MomentsLike::getPostId, postIds)
                        .eq(MomentsLike::getUserId, currentUserId)
        );
        java.util.Set<Integer> likedPostIds = myLikes == null ? java.util.Set.of() : myLikes.stream()
                .map(MomentsLike::getPostId).collect(Collectors.toSet());

        // 一次查出所有相关用户昵称
        java.util.Set<String> allUserIds = new java.util.HashSet<>();
        likesByPost.values().forEach(likes -> likes.forEach(l -> allUserIds.add(l.getUserId())));
        commentsByPost.values().forEach(comments -> comments.forEach(c -> {
            allUserIds.add(c.getUserId());
            if (c.getReplyToUserId() != null && !c.getReplyToUserId().isEmpty()) {
                allUserIds.add(c.getReplyToUserId());
            }
        }));
        Map<String, String> userNicknameMap = getUserNicknameMap(new ArrayList<>(allUserIds));

        for (MomentsTimelineRes post : posts) {
            Integer postId = post.getPostId();
            List<MomentsMedia> mediaList = mediaByPost.getOrDefault(postId, List.of());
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

            List<MomentsLike> likes = likesByPost.getOrDefault(postId, List.of());
            List<MomentsTimelineRes.MomentsLikeRes> likeResList = new ArrayList<>();
            for (MomentsLike like : likes) {
                MomentsTimelineRes.MomentsLikeRes likeRes = new MomentsTimelineRes.MomentsLikeRes();
                likeRes.setUserId(like.getUserId());
                likeRes.setNickname(userNicknameMap.getOrDefault(like.getUserId(), "未知用户"));
                likeResList.add(likeRes);
            }
            post.setLikeList(likeResList);
            post.setLikeCount(likeCountMap.getOrDefault(postId, (long) likeResList.size()));
            post.setLiked(likedPostIds.contains(postId));

            List<MomentsComment> comments = commentsByPost.getOrDefault(postId, List.of());
            List<MomentsCommentRes> commentResList = buildCommentList(comments, userNicknameMap);
            post.setCommentList(commentResList);
            post.setCommentCount(commentCountMap.getOrDefault(postId, (long) commentResList.size()));
        }
    }

    private Map<Integer, Long> toCountMap(List<MomentsPostCountRes> counts) {
        Map<Integer, Long> map = new java.util.HashMap<>();
        if (counts != null) {
            for (MomentsPostCountRes count : counts) {
                if (count != null && count.getPostId() != null && count.getTotal() != null) {
                    map.put(count.getPostId(), count.getTotal());
                }
            }
        }
        return map;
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
    private List<MomentsCommentRes> buildCommentList(List<MomentsComment> comments, Map<String, String> nicknameMap) {
        if (comments == null || comments.isEmpty()) {
            return List.of();
        }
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
