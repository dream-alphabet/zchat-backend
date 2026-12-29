package code.dream.zchat.service.impl;

import code.dream.zchat.config.AppConfigProperties;
import code.dream.zchat.entity.po.MomentsPost;
import code.dream.zchat.entity.po.User;
import code.dream.zchat.entity.req.moments.PublishMomentsReq;
import code.dream.zchat.entity.res.moments.MomentsPostRes;
import code.dream.zchat.exception.AppException;
import code.dream.zchat.entity.po.MomentsComment;
import code.dream.zchat.entity.po.MomentsLike;
import code.dream.zchat.entity.res.common.PageRes;
import code.dream.zchat.entity.res.moments.MomentsPostCountRes;
import code.dream.zchat.entity.res.moments.MomentsTimelineRes;
import code.dream.zchat.mapper.*;
import code.dream.zchat.service.ChatFileService;
import code.dream.zchat.utils.UserContextUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class MomentsPostServiceImplTest {

    @Mock
    MomentsPostMapper momentsPostMapper;
    @Mock
    ChatFileService chatFileService;
    @Mock
    MomentsMediaMapper momentsMediaMapper;
    @Mock
    MomentsLikeMapper momentsLikeMapper;
    @Mock
    MomentsCommentMapper momentsCommentMapper;
    @Mock
    UserMapper userMapper;
    @Mock
    UserContactMapper userContactMapper;
    @Mock
    AppConfigProperties appConfigProperties;
    @Mock
    code.dream.zchat.websocket.utils.ChannelContextUtils channelContextUtils;
    @Mock
    TransactionTemplate transactionTemplate;

    MomentsPostServiceImpl service;

    @BeforeEach
    void setUp() {
        com.baomidou.mybatisplus.core.metadata.TableInfoHelper.initTableInfo(
                new org.apache.ibatis.builder.MapperBuilderAssistant(
                        new com.baomidou.mybatisplus.core.MybatisConfiguration(), ""),
                User.class);
        lenient().when(transactionTemplate.execute(any())).thenAnswer(invocation -> {
            TransactionCallback<?> callback = invocation.getArgument(0);
            return callback.doInTransaction(mock(TransactionStatus.class));
        });
        service = new MomentsPostServiceImpl(chatFileService, momentsMediaMapper, momentsLikeMapper,
                momentsCommentMapper, userMapper, userContactMapper, appConfigProperties, channelContextUtils,
                transactionTemplate);
        ReflectionTestUtils.setField(service, "baseMapper", momentsPostMapper);
        User user = new User();
        user.setUserId("U1");
        UserContextUtils.setUser(user);
    }

    @AfterEach
    void tearDown() {
        UserContextUtils.removeUser();
    }

    // 文字和文件都为空直接拒绝
    @Test
    void publishEmptyContentRejected() {
        assertThatThrownBy(() -> service.publish(new PublishMomentsReq()))
                .isInstanceOf(AppException.class)
                .hasMessage("内容不能为空");
        verify(momentsPostMapper, never()).insert(any(MomentsPost.class));
    }

    // 可见用户不能包含自己
    @Test
    void publishVisibleUsersContainingSelfRejected() {
        PublishMomentsReq req = new PublishMomentsReq();
        req.setContent("hi");
        req.setVisibleType(2);
        req.setVisibleUsers("[\"U1\"]");

        assertThatThrownBy(() -> service.publish(req))
                .isInstanceOf(AppException.class)
                .hasMessage("可见用户不能包含自己");
    }

    // 非部分可见时不解析 visibleUsers，超长字符串直接拒绝（避免超大 JSON 打满内存）
    @Test
    void publishHugeVisibleUsersRejected() {
        PublishMomentsReq req = new PublishMomentsReq();
        req.setContent("hi");
        req.setVisibleType(0);
        req.setVisibleUsers("x".repeat(20001));

        assertThatThrownBy(() -> service.publish(req))
                .isInstanceOf(AppException.class)
                .hasMessage("可见用户列表过长");
        verify(momentsPostMapper, never()).insert(any(MomentsPost.class));
    }

    // 时间线一次批量查询点赞/评论并返回总数，不再按动态逐条查库
    @Test
    void timelineLoadsBatchWithTotals() {
        MomentsTimelineRes post = new MomentsTimelineRes();
        post.setPostId(1);
        post.setUserId("U1");
        when(momentsPostMapper.getTimeline("U1", 0, 10)).thenReturn(new java.util.ArrayList<>(List.of(post)));
        when(momentsPostMapper.getTimelineCount("U1")).thenReturn(1L);
        when(momentsMediaMapper.selectList(any())).thenReturn(List.of());
        MomentsLike like = new MomentsLike();
        like.setPostId(1);
        like.setUserId("U1");
        when(momentsLikeMapper.selectTimelineLikes(anyList(), anyInt())).thenReturn(List.of(like));
        MomentsComment comment = new MomentsComment();
        comment.setId(1);
        comment.setPostId(1);
        comment.setUserId("U1");
        comment.setContent("c");
        comment.setStatus(0);
        when(momentsCommentMapper.selectTimelineComments(anyList(), anyInt())).thenReturn(List.of(comment));
        MomentsPostCountRes likeCount = new MomentsPostCountRes();
        likeCount.setPostId(1);
        likeCount.setTotal(500L);
        when(momentsLikeMapper.countByPostIds(anyList())).thenReturn(List.of(likeCount));
        MomentsPostCountRes commentCount = new MomentsPostCountRes();
        commentCount.setPostId(1);
        commentCount.setTotal(80L);
        when(momentsCommentMapper.countByPostIds(anyList())).thenReturn(List.of(commentCount));
        when(momentsLikeMapper.selectList(any())).thenReturn(List.of(like));
        when(userMapper.selectByIds(anyList())).thenReturn(List.of());

        PageRes<MomentsTimelineRes> res = service.getTimeline(1, 10);

        MomentsTimelineRes got = res.getList().get(0);
        assertThat(got.getLikeCount()).isEqualTo(500L);
        assertThat(got.getCommentCount()).isEqualTo(80L);
        assertThat(got.getLiked()).isTrue();
        verify(momentsLikeMapper, times(1)).selectTimelineLikes(anyList(), anyInt());
        verify(momentsCommentMapper, times(1)).selectTimelineComments(anyList(), anyInt());
    }

    // 朋友圈只支持图片，其他文件类型拒绝
    @Test
    void publishUnsupportedFileTypeRejected() {
        PublishMomentsReq req = new PublishMomentsReq();
        MockMultipartFile txt = new MockMultipartFile("files", "a.txt", "text/plain",
                "hello".getBytes(StandardCharsets.UTF_8));
        req.setFiles(List.of(txt));

        assertThatThrownBy(() -> service.publish(req))
                .isInstanceOf(AppException.class)
                .hasMessage("不支持的文件类型");
        verify(momentsMediaMapper, never()).insert(any(code.dream.zchat.entity.po.MomentsMedia.class));
    }

    // 客户端还没有视频发布入口，后端先拒绝视频，避免出现无法从 App 发布的数据
    @Test
    void publishVideoRejected() {
        PublishMomentsReq req = new PublishMomentsReq();
        MockMultipartFile mp4 = new MockMultipartFile("files", "a.mp4", "video/mp4",
                "video".getBytes(StandardCharsets.UTF_8));
        req.setFiles(List.of(mp4));

        assertThatThrownBy(() -> service.publish(req))
                .isInstanceOf(AppException.class)
                .hasMessage("暂不支持发布视频");
        verify(momentsMediaMapper, never()).insert(any(code.dream.zchat.entity.po.MomentsMedia.class));
    }

    // 发布响应带上创建时间（原来依赖数据库默认值导致返回 null）
    @Test
    void publishResponseHasCreateTime() {
        when(momentsPostMapper.insert(any(MomentsPost.class))).thenReturn(1);
        PublishMomentsReq req = new PublishMomentsReq();
        req.setContent("hello");

        MomentsPostRes res = service.publish(req);

        assertThat(res.getCreateTime()).isNotNull();
        assertThat(res.getContent()).isEqualTo("hello");
    }
}
