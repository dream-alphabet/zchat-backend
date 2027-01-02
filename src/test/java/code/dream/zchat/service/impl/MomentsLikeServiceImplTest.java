package code.dream.zchat.service.impl;

import code.dream.zchat.entity.po.MomentsLike;
import code.dream.zchat.entity.po.MomentsPost;
import code.dream.zchat.entity.po.User;
import code.dream.zchat.entity.po.UserContact;
import code.dream.zchat.exception.AppException;
import code.dream.zchat.mapper.MomentsLikeMapper;
import code.dream.zchat.mapper.MomentsPostMapper;
import code.dream.zchat.mapper.UserContactMapper;
import code.dream.zchat.mapper.UserMapper;
import code.dream.zchat.websocket.utils.ChannelContextUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class MomentsLikeServiceImplTest {

    @Mock
    MomentsPostMapper momentsPostMapper;
    @Mock
    UserContactMapper userContactMapper;
    @Mock
    MomentsLikeMapper momentsLikeMapper;
    @Mock
    UserMapper userMapper;
    @Mock
    ChannelContextUtils channelContextUtils;

    MomentsLikeServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new MomentsLikeServiceImpl(momentsPostMapper, userContactMapper, userMapper, channelContextUtils);
        ReflectionTestUtils.setField(service, "baseMapper", momentsLikeMapper);
    }

    // 公开动态非好友也不能通过 postId 点赞
    @Test
    void likePublicPostByStrangerRejected() {
        MomentsPost post = new MomentsPost();
        post.setUserId("U1");
        post.setStatus(0);
        post.setVisibleType(0);
        when(momentsPostMapper.selectById(3)).thenReturn(post);
        when(userContactMapper.findByUserIdAndContactId("U9", "U1")).thenReturn(null);

        assertThatThrownBy(() -> service.toggleLike(3, "U9"))
                .isInstanceOf(AppException.class)
                .hasMessage("动态不存在");
        verify(momentsLikeMapper, never()).insert(any(MomentsLike.class));
    }

    // 返回最终点赞状态，供前端直接覆盖本地状态
    @Test
    void toggleLikeReturnsFinalState() {
        MomentsPost post = new MomentsPost();
        post.setUserId("U1");
        post.setStatus(0);
        post.setVisibleType(0);
        when(momentsPostMapper.selectById(3)).thenReturn(post);
        when(momentsLikeMapper.selectOne(any(), eq(true))).thenReturn(null);
        when(momentsLikeMapper.insert(any(MomentsLike.class))).thenReturn(1);

        assertThat(service.toggleLike(3, "U1")).isTrue();

        MomentsLike existing = new MomentsLike();
        existing.setPostId(3);
        existing.setUserId("U1");
        when(momentsLikeMapper.selectOne(any(), eq(true))).thenReturn(existing);
        when(momentsLikeMapper.delete(any())).thenReturn(1);

        assertThat(service.toggleLike(3, "U1")).isFalse();
    }

    // 并发点赞撞主键时吞掉重复键，最终状态仍为已点赞
    @Test
    void toggleLikeDuplicateKeyReturnsLiked() {
        MomentsPost post = new MomentsPost();
        post.setUserId("U1");
        post.setStatus(0);
        post.setVisibleType(0);
        when(momentsPostMapper.selectById(3)).thenReturn(post);
        when(momentsLikeMapper.selectOne(any(), eq(true))).thenReturn(null);
        when(momentsLikeMapper.insert(any(MomentsLike.class)))
                .thenThrow(new org.springframework.dao.DuplicateKeyException("dup"));

        assertThat(service.toggleLike(3, "U1")).isTrue();
    }

    @Test
    void likeNotifiesPostAuthor() {
        MomentsPost post = new MomentsPost();
        post.setUserId("U1");
        post.setStatus(0);
        post.setVisibleType(0);
        when(momentsPostMapper.selectById(3)).thenReturn(post);
        UserContact friend = new UserContact();
        friend.setUserId("U2");
        friend.setContactId("U1");
        friend.setStatus(1);
        when(userContactMapper.findByUserIdAndContactId("U2", "U1")).thenReturn(friend);
        when(momentsLikeMapper.selectOne(any(), eq(true))).thenReturn(null);
        when(momentsLikeMapper.insert(any(MomentsLike.class))).thenReturn(1);
        User actor = new User();
        actor.setUserId("U2");
        actor.setNickname("李四");
        when(userMapper.selectById("U2")).thenReturn(actor);

        assertThat(service.toggleLike(3, "U2")).isTrue();

        org.mockito.ArgumentCaptor<cn.hutool.json.JSONObject> captor =
                org.mockito.ArgumentCaptor.forClass(cn.hutool.json.JSONObject.class);
        verify(channelContextUtils).sendMomentsInteraction(eq("U1"), captor.capture());
        assertThat(captor.getValue().getStr("action")).isEqualTo("like");
        assertThat(captor.getValue().getInt("postId")).isEqualTo(3);
        assertThat(captor.getValue().getStr("userId")).isEqualTo("U2");
        assertThat(captor.getValue().getStr("nickname")).isEqualTo("李四");
        assertThat(captor.getValue().getStr("content")).isEmpty();
        assertThat(captor.getValue().getLong("createTime")).isNotNull();
    }

    @Test
    void likeByPostOwnerDoesNotNotify() {
        MomentsPost post = new MomentsPost();
        post.setUserId("U1");
        post.setStatus(0);
        post.setVisibleType(0);
        when(momentsPostMapper.selectById(3)).thenReturn(post);
        when(momentsLikeMapper.selectOne(any(), eq(true))).thenReturn(null);
        when(momentsLikeMapper.insert(any(MomentsLike.class))).thenReturn(1);

        assertThat(service.toggleLike(3, "U1")).isTrue();

        verifyNoInteractions(channelContextUtils);
    }

    @Test
    void unlikeDoesNotNotify() {
        MomentsPost post = new MomentsPost();
        post.setUserId("U1");
        post.setStatus(0);
        post.setVisibleType(0);
        when(momentsPostMapper.selectById(3)).thenReturn(post);
        UserContact friend = new UserContact();
        friend.setUserId("U2");
        friend.setContactId("U1");
        friend.setStatus(1);
        when(userContactMapper.findByUserIdAndContactId("U2", "U1")).thenReturn(friend);
        MomentsLike existing = new MomentsLike();
        existing.setPostId(3);
        existing.setUserId("U2");
        when(momentsLikeMapper.selectOne(any(), eq(true))).thenReturn(existing);
        when(momentsLikeMapper.delete(any())).thenReturn(1);

        assertThat(service.toggleLike(3, "U2")).isFalse();

        verifyNoInteractions(channelContextUtils);
    }
}
