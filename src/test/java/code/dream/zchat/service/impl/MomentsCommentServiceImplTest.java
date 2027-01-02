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
import code.dream.zchat.websocket.utils.ChannelContextUtils;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class MomentsCommentServiceImplTest {

    @Mock
    UserMapper userMapper;
    @Mock
    MomentsPostMapper momentsPostMapper;
    @Mock
    MomentsCommentMapper momentsCommentMapper;
    @Mock
    UserContactMapper userContactMapper;
    @Mock
    ChannelContextUtils channelContextUtils;

    MomentsCommentServiceImpl service;

    @BeforeEach
    void setUp() {
        com.baomidou.mybatisplus.core.metadata.TableInfoHelper.initTableInfo(
                new org.apache.ibatis.builder.MapperBuilderAssistant(
                        new com.baomidou.mybatisplus.core.MybatisConfiguration(), ""),
                MomentsComment.class);
        service = new MomentsCommentServiceImpl(userMapper, momentsPostMapper, userContactMapper, channelContextUtils);
        ReflectionTestUtils.setField(service, "baseMapper", momentsCommentMapper);
    }

    private AddCommentReq req(String content) {
        AddCommentReq req = new AddCommentReq();
        req.setContent(content);
        return req;
    }

    // 已删除的动态作者也不能继续评论
    @Test
    void commentOnDeletedPostByOwnerRejected() {
        MomentsPost post = new MomentsPost();
        post.setUserId("U1");
        post.setStatus(-1);
        when(momentsPostMapper.selectByIdForUpdate(3)).thenReturn(post);

        assertThatThrownBy(() -> service.addComment(3, "U1", req("hi")))
                .isInstanceOf(AppException.class)
                .hasMessage("动态不存在");
        verifyNoInteractions(momentsCommentMapper);
    }

    // 非作者且不可见时拒绝评论
    @Test
    void commentOnPrivatePostByOtherRejected() {
        MomentsPost post = new MomentsPost();
        post.setUserId("U1");
        post.setStatus(0);
        post.setVisibleType(1);
        when(momentsPostMapper.selectByIdForUpdate(3)).thenReturn(post);

        assertThatThrownBy(() -> service.addComment(3, "U2", req("hi")))
                .isInstanceOf(AppException.class)
                .hasMessage("动态不存在");
        verifyNoInteractions(momentsCommentMapper);
    }

    // 公开动态非好友也不能评论（按 postId 猜测越权）
    @Test
    void commentOnPublicPostByStrangerRejected() {
        MomentsPost post = new MomentsPost();
        post.setUserId("U1");
        post.setStatus(0);
        post.setVisibleType(0);
        when(momentsPostMapper.selectByIdForUpdate(3)).thenReturn(post);
        when(userContactMapper.findByUserIdAndContactId("U9", "U1")).thenReturn(null);

        assertThatThrownBy(() -> service.addComment(3, "U9", req("hi")))
                .isInstanceOf(AppException.class)
                .hasMessage("动态不存在");
        verifyNoInteractions(momentsCommentMapper);
    }

    // 不能伪造回复对象（只能回复父评论作者或动态作者）
    @Test
    void forgedReplyToUserRejected() {
        MomentsPost post = new MomentsPost();
        post.setUserId("U1");
        post.setStatus(0);
        post.setVisibleType(0);
        when(momentsPostMapper.selectByIdForUpdate(3)).thenReturn(post);
        MomentsComment parent = new MomentsComment();
        parent.setId(5);
        parent.setPostId(3);
        parent.setUserId("U2");
        parent.setStatus(0);
        when(momentsCommentMapper.selectById(5)).thenReturn(parent);
        AddCommentReq req = req("hi");
        req.setParentId(5);
        req.setReplyToUserId("U9");

        assertThatThrownBy(() -> service.addComment(3, "U1", req))
                .isInstanceOf(AppException.class)
                .hasMessage("被回复用户无效");
        verify(momentsCommentMapper, never()).insert(any(MomentsComment.class));
    }

    // 删除评论级联删除子回复并返回实际删除条数
    @Test
    void deleteCommentReturnsCascadeCount() {
        MomentsPost post = new MomentsPost();
        post.setUserId("U1");
        post.setStatus(0);
        post.setVisibleType(0);
        MomentsComment comment = new MomentsComment();
        comment.setId(5);
        comment.setPostId(3);
        comment.setStatus(0);
        MomentsComment child = new MomentsComment();
        child.setId(6);
        child.setPostId(3);
        child.setParentId(5);
        child.setStatus(0);
        when(momentsCommentMapper.selectByIdForUpdate(5)).thenReturn(comment);
        when(momentsPostMapper.selectByIdForUpdate(3)).thenReturn(post);
        when(momentsCommentMapper.markDeletedByIds(java.util.List.of(5))).thenReturn(1);
        when(momentsCommentMapper.selectChildIds(java.util.List.of(5))).thenReturn(java.util.List.of(6));
        when(momentsCommentMapper.markDeletedByIds(java.util.List.of(6))).thenReturn(1);
        when(momentsCommentMapper.selectChildIds(java.util.List.of(6))).thenReturn(java.util.List.of());

        int deleted = service.deleteComment(5, "U1");

        org.assertj.core.api.Assertions.assertThat(deleted).isEqualTo(2);
        // 必须先锁评论行再锁动态行，避免等待动态锁期间新提交的回复被旧快照漏掉
        org.mockito.InOrder lockOrder = inOrder(momentsCommentMapper, momentsPostMapper);
        lockOrder.verify(momentsCommentMapper).selectByIdForUpdate(5);
        lockOrder.verify(momentsPostMapper).selectByIdForUpdate(3);
        verify(momentsCommentMapper).markDeletedByIds(java.util.List.of(5));
        verify(momentsCommentMapper).markDeletedByIds(java.util.List.of(6));
        verify(momentsCommentMapper, never()).selectList(any());
    }

    // 已删除的评论再次删除直接拒绝
    @Test
    void deleteDeletedCommentRejected() {
        MomentsComment comment = new MomentsComment();
        comment.setId(5);
        comment.setPostId(3);
        comment.setStatus(-1);
        when(momentsCommentMapper.selectByIdForUpdate(5)).thenReturn(comment);

        assertThatThrownBy(() -> service.deleteComment(5, "U1"))
                .isInstanceOf(AppException.class)
                .hasMessage("评论不存在");
        verify(momentsCommentMapper, never()).update(any(), any());
    }

    // 评论分页返回总数/页数并补全昵称
    @Test
    void commentPageReturnsTotalAndNickname() {
        MomentsPost post = new MomentsPost();
        post.setUserId("U1");
        post.setStatus(0);
        post.setVisibleType(1);
        when(momentsPostMapper.selectById(3)).thenReturn(post);
        MomentsComment comment = new MomentsComment();
        comment.setId(5);
        comment.setPostId(3);
        comment.setUserId("U1");
        comment.setContent("hi");
        Page<MomentsComment> page = new Page<>(2, 10);
        page.setRecords(java.util.List.of(comment));
        page.setTotal(11);
        when(momentsCommentMapper.selectPage(any(Page.class), any())).thenReturn(page);
        User user = new User();
        user.setUserId("U1");
        user.setNickname("nick");
        when(userMapper.selectByIds(any())).thenReturn(java.util.List.of(user));

        PageRes<MomentsCommentRes> res = service.getCommentList(3, "U1", 2, 10);

        org.assertj.core.api.Assertions.assertThat(res.getTotal()).isEqualTo(11);
        org.assertj.core.api.Assertions.assertThat(res.getPages()).isEqualTo(2);
        org.assertj.core.api.Assertions.assertThat(res.getList()).hasSize(1);
        org.assertj.core.api.Assertions.assertThat(res.getList().get(0).getNickname()).isEqualTo("nick");
    }

    @Test
    void commentNotifiesPostAuthor() {
        MomentsPost post = new MomentsPost();
        post.setUserId("U1");
        post.setStatus(0);
        post.setVisibleType(0);
        when(momentsPostMapper.selectByIdForUpdate(3)).thenReturn(post);
        UserContact friend = new UserContact();
        friend.setUserId("U2");
        friend.setContactId("U1");
        friend.setStatus(1);
        when(userContactMapper.findByUserIdAndContactId("U2", "U1")).thenReturn(friend);
        when(momentsCommentMapper.insert(any(MomentsComment.class))).thenReturn(1);
        User actor = new User();
        actor.setUserId("U2");
        actor.setNickname("李四");
        when(userMapper.selectById("U2")).thenReturn(actor);

        service.addComment(3, "U2", req("赞"));

        org.mockito.ArgumentCaptor<cn.hutool.json.JSONObject> captor =
                org.mockito.ArgumentCaptor.forClass(cn.hutool.json.JSONObject.class);
        verify(channelContextUtils).sendMomentsInteraction(eq("U1"), captor.capture());
        assertThat(captor.getValue().getStr("action")).isEqualTo("comment");
        assertThat(captor.getValue().getInt("postId")).isEqualTo(3);
        assertThat(captor.getValue().getStr("userId")).isEqualTo("U2");
        assertThat(captor.getValue().getStr("nickname")).isEqualTo("李四");
        assertThat(captor.getValue().getStr("content")).isEqualTo("赞");
    }

    @Test
    void commentByAuthorDoesNotNotify() {
        MomentsPost post = new MomentsPost();
        post.setUserId("U1");
        post.setStatus(0);
        post.setVisibleType(0);
        when(momentsPostMapper.selectByIdForUpdate(3)).thenReturn(post);
        when(momentsCommentMapper.insert(any(MomentsComment.class))).thenReturn(1);

        service.addComment(3, "U1", req("自己评论"));

        verifyNoInteractions(channelContextUtils);
    }

    @Test
    void replyNotifiesRepliedUser() {
        MomentsPost post = new MomentsPost();
        post.setUserId("U1");
        post.setStatus(0);
        post.setVisibleType(0);
        when(momentsPostMapper.selectByIdForUpdate(3)).thenReturn(post);
        MomentsComment parent = new MomentsComment();
        parent.setId(5);
        parent.setPostId(3);
        parent.setUserId("U3");
        parent.setStatus(0);
        when(momentsCommentMapper.selectById(5)).thenReturn(parent);
        UserContact friend = new UserContact();
        friend.setUserId("U2");
        friend.setContactId("U1");
        friend.setStatus(1);
        when(userContactMapper.findByUserIdAndContactId("U2", "U1")).thenReturn(friend);
        when(momentsCommentMapper.insert(any(MomentsComment.class))).thenReturn(1);
        User actor = new User();
        actor.setUserId("U2");
        actor.setNickname("李四");
        when(userMapper.selectById("U2")).thenReturn(actor);
        User replied = new User();
        replied.setUserId("U3");
        replied.setNickname("王五");
        when(userMapper.selectById("U3")).thenReturn(replied);
        AddCommentReq req = req("回复你");
        req.setParentId(5);
        req.setReplyToUserId("U3");

        service.addComment(3, "U2", req);

        verify(channelContextUtils).sendMomentsInteraction(eq("U1"), argThat(p ->
                p instanceof cn.hutool.json.JSONObject j && "comment".equals(j.getStr("action"))));
        verify(channelContextUtils).sendMomentsInteraction(eq("U3"), argThat(p ->
                p instanceof cn.hutool.json.JSONObject j && "reply".equals(j.getStr("action"))));
        verify(channelContextUtils, times(2)).sendMomentsInteraction(anyString(), any());
    }
}
