package code.dream.zchat.service.impl;

import code.dream.zchat.entity.po.MomentsComment;
import code.dream.zchat.entity.po.MomentsPost;
import code.dream.zchat.entity.po.User;
import code.dream.zchat.entity.po.UserContact;
import code.dream.zchat.entity.req.moments.AddCommentReq;
import code.dream.zchat.entity.res.common.PageRes;
import code.dream.zchat.entity.res.moments.MomentsCommentRes;
import code.dream.zchat.exception.AppException;
import code.dream.zchat.mapper.MomentsCommentMapper;
import code.dream.zchat.mapper.MomentsPostMapper;
import code.dream.zchat.mapper.UserContactMapper;
import code.dream.zchat.mapper.UserMapper;
import code.dream.zchat.service.IMomentsCommentService;
import code.dream.zchat.service.MomentsVisibility;
import code.dream.zchat.utils.StringTools;
import code.dream.zchat.utils.TransactionUtils;
import code.dream.zchat.utils.UserContextUtils;
import code.dream.zchat.websocket.utils.ChannelContextUtils;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * <p>
 * 评论表 服务实现类
 * </p>
 *
 * @author dream
 * @since 2026-08-12
 */
@Service
@RequiredArgsConstructor
public class MomentsCommentServiceImpl extends ServiceImpl<MomentsCommentMapper, MomentsComment> implements IMomentsCommentService {

    private final UserMapper userMapper;
    private final MomentsPostMapper momentsPostMapper;
    private final UserContactMapper userContactMapper;
    private final ChannelContextUtils channelContextUtils;

    // 校验动态存在、未删除且当前用户可互动（作者或好友且可见）；lock=true 时锁定动态行
    private MomentsPost checkInteractablePost(Integer postId, String userId, boolean lock) {
        MomentsPost post = lock ? momentsPostMapper.selectByIdForUpdate(postId)
                : momentsPostMapper.selectById(postId);
        if (post == null || !Integer.valueOf(0).equals(post.getStatus())) {
            throw new AppException("动态不存在");
        }
        UserContact contact = null;
        UserContact reverse = null;
        if (!post.getUserId().equals(userId)) {
            contact = userContactMapper.findByUserIdAndContactId(userId, post.getUserId());
            reverse = userContactMapper.findByUserIdAndContactId(post.getUserId(), userId);
        }
        if (!MomentsVisibility.canInteract(post, userId, contact, reverse)) {
            throw new AppException("动态不存在");
        }
        return post;
    }

    private MomentsPost checkInteractablePost(Integer postId, String userId) {
        return checkInteractablePost(postId, userId, false);
    }

    @Override
    @Transactional
    public MomentsCommentRes addComment(Integer postId, String userId, AddCommentReq req) {
        // 与 deleteComment 一样先锁动态行，保证父评论状态在插入前不会被并发级联删除
        MomentsPost post = checkInteractablePost(postId, userId, true);
        // 校验父评论属于同一动态
        MomentsComment parent = null;
        if (req.getParentId() != null) {
            parent = getById(req.getParentId());
            if (parent == null || !parent.getPostId().equals(postId) || !Integer.valueOf(0).equals(parent.getStatus())) {
                throw new AppException("父评论不存在");
            }
        }
        // 回复对象只能是父评论作者或动态作者，防止伪造 @ 关系
        String replyToUserId = req.getReplyToUserId();
        if (replyToUserId != null && !replyToUserId.isEmpty()) {
            if (parent == null
                    || (!replyToUserId.equals(parent.getUserId()) && !replyToUserId.equals(post.getUserId()))) {
                throw new AppException("被回复用户无效");
            }
        }
        // 校验被回复用户存在（只查一次，生成响应时复用）
        User replyToUser = null;
        if (replyToUserId != null && !replyToUserId.isEmpty()) {
            replyToUser = userMapper.selectById(replyToUserId);
            if (replyToUser == null) {
                throw new AppException("被回复用户不存在");
            }
        }
        MomentsComment comment = new MomentsComment();
        comment.setPostId(postId);
        comment.setUserId(userId);
        comment.setContent(req.getContent());
        comment.setParentId(req.getParentId());
        comment.setReplyToUserId(replyToUserId);
        comment.setStatus(0);
        comment.setCreateTime(java.time.LocalDateTime.now());

        save(comment);

        // 评论者信息优先复用当前请求上下文
        User contextUser = UserContextUtils.getUser();
        User user = (contextUser != null && userId.equals(contextUser.getUserId()))
                ? contextUser : userMapper.selectById(userId);
        String nickname = (user != null) ? user.getNickname() : "未知用户";
        String replyToNickname = replyToUser == null ? null : replyToUser.getNickname();

        MomentsCommentRes res = new MomentsCommentRes();
        res.setId(comment.getId());
        res.setPostId(comment.getPostId());
        res.setUserId(comment.getUserId());
        res.setNickname(nickname);
        res.setParentId(comment.getParentId());
        res.setReplyToUserId(comment.getReplyToUserId());
        res.setReplyToNickname(replyToNickname);
        res.setContent(comment.getContent());
        res.setCreateTime(comment.getCreateTime());

        // 事务提交后再推送互动提醒：作者收到评论，被回复人（非作者本人）收到回复
        if (post.getUserId() != null && !post.getUserId().equals(userId)) {
            pushInteraction(post.getUserId(), "comment", postId, userId, nickname, comment.getContent());
        }
        if (replyToUserId != null && !replyToUserId.isEmpty()
                && !replyToUserId.equals(userId) && !replyToUserId.equals(post.getUserId())) {
            pushInteraction(replyToUserId, "reply", postId, userId, nickname, comment.getContent());
        }

        return res;
    }

    private void pushInteraction(String toUserId, String action, Integer postId, String actorId,
                                 String nickname, String content) {
        String raw = content == null ? "" : content;
        String preview = raw.codePointCount(0, raw.length()) > 100
                ? StringTools.substringByCodePoints(raw, 100) : raw;
        cn.hutool.json.JSONObject payload = new cn.hutool.json.JSONObject();
        payload.set("action", action);
        payload.set("postId", postId);
        payload.set("userId", actorId);
        payload.set("nickname", nickname == null ? "" : nickname);
        payload.set("content", preview);
        payload.set("createTime", System.currentTimeMillis());
        TransactionUtils.afterCommit(() -> channelContextUtils.sendMomentsInteraction(toUserId, payload));
    }

    @Override
    @Transactional
    public int deleteComment(Integer commentId, String userId) {
        // 先锁定读评论行（当前读，不建立一致性快照），再锁动态行；避免等待动态锁期间新提交的回复被旧快照漏掉
        MomentsComment comment = baseMapper.selectByIdForUpdate(commentId);
        if (comment == null || !Integer.valueOf(0).equals(comment.getStatus())) {
            throw new AppException("评论不存在");
        }

        // 锁定动态行，与 addComment 串行，避免删除过程中又有新回复挂到被删评论下
        MomentsPost post = momentsPostMapper.selectByIdForUpdate(comment.getPostId());
        if (post == null || !post.getUserId().equals(userId)) {
            throw new AppException("无权限删除此评论");
        }

        // 按层分批标记并只带下一层 id，内存不随整帖评论内容/总后代数量膨胀
        List<Integer> frontier = List.of(commentId);
        int deleted = 0;
        while (!frontier.isEmpty()) {
            for (int i = 0; i < frontier.size(); i += 500) {
                deleted += baseMapper.markDeletedByIds(
                        frontier.subList(i, Math.min(frontier.size(), i + 500)));
            }
            List<Integer> children = new ArrayList<>();
            for (int i = 0; i < frontier.size(); i += 500) {
                children.addAll(baseMapper.selectChildIds(
                        frontier.subList(i, Math.min(frontier.size(), i + 500))));
            }
            frontier = children;
        }
        return deleted;
    }

    @Override
    public PageRes<MomentsCommentRes> getCommentList(Integer postId, String userId, int page, int pageSize) {
        checkInteractablePost(postId, userId);
        Page<MomentsComment> commentPage = page(new Page<>(page, pageSize),
                new LambdaQueryWrapper<MomentsComment>()
                        .eq(MomentsComment::getPostId, postId)
                        .eq(MomentsComment::getStatus, 0)
                        .orderByDesc(MomentsComment::getCreateTime)
                        .orderByDesc(MomentsComment::getId));
        List<MomentsComment> records = commentPage.getRecords();
        Set<String> userIds = new HashSet<>();
        for (MomentsComment comment : records) {
            userIds.add(comment.getUserId());
            if (comment.getReplyToUserId() != null && !comment.getReplyToUserId().isEmpty()) {
                userIds.add(comment.getReplyToUserId());
            }
        }
        Map<String, String> nicknameMap = new HashMap<>();
        if (!userIds.isEmpty()) {
            List<User> users = userMapper.selectByIds(userIds);
            if (users != null) {
                for (User user : users) {
                    nicknameMap.put(user.getUserId(), user.getNickname());
                }
            }
        }
        List<MomentsCommentRes> list = new ArrayList<>();
        for (MomentsComment comment : records) {
            MomentsCommentRes res = new MomentsCommentRes();
            res.setId(comment.getId());
            res.setPostId(comment.getPostId());
            res.setUserId(comment.getUserId());
            res.setNickname(nicknameMap.getOrDefault(comment.getUserId(), "未知用户"));
            res.setParentId(comment.getParentId());
            res.setReplyToUserId(comment.getReplyToUserId());
            res.setReplyToNickname(comment.getReplyToUserId() == null ? null
                    : nicknameMap.getOrDefault(comment.getReplyToUserId(), "未知用户"));
            res.setContent(comment.getContent());
            res.setCreateTime(comment.getCreateTime());
            list.add(res);
        }
        PageRes<MomentsCommentRes> res = new PageRes<>();
        res.setList(list);
        res.setTotal(commentPage.getTotal());
        res.setPages(commentPage.getPages());
        return res;
    }
}
