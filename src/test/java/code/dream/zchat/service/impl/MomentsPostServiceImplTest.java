package code.dream.zchat.service.impl;

import code.dream.zchat.config.AppConfigProperties;
import code.dream.zchat.entity.enums.FileTypeEnum;
import code.dream.zchat.entity.po.ChatFile;
import code.dream.zchat.entity.po.MomentsMedia;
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
import code.dream.zchat.utils.RedisUtils;
import code.dream.zchat.utils.FileTools;
import code.dream.zchat.utils.UserContextUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import javax.imageio.ImageIO;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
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
    @Mock
    RedisUtils redisUtils;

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
        lenient().when(redisUtils.tryAddQuota(anyString(), anyString(), anyLong(), anyLong(), anyLong())).thenReturn(true);
        service = new MomentsPostServiceImpl(chatFileService, momentsMediaMapper, momentsLikeMapper,
                momentsCommentMapper, userMapper, userContactMapper, appConfigProperties, channelContextUtils,
                transactionTemplate, redisUtils);
        ReflectionTestUtils.setField(service, "baseMapper", momentsPostMapper);
        User user = new User();
        user.setUserId("U1");
        UserContextUtils.setUser(user);
    }

    @AfterEach
    void tearDown() {
        UserContextUtils.removeUser();
    }

    private static byte[] png() {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB), "png", out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // 文字和文件都为空直接拒绝
    @Test
    void publishEmptyContentRejected() {
        assertThatThrownBy(() -> service.publish(new PublishMomentsReq()))
                .isInstanceOf(AppException.class)
                .hasMessage("内容不能为空");
        verify(momentsPostMapper, never()).insert(any(MomentsPost.class));
    }

    // 图片上传流量超出配额时在落盘前拒绝，不准备临时文件也不写库
    @Test
    void publishOverUploadQuotaRejected() {
        PublishMomentsReq req = new PublishMomentsReq();
        req.setContent("带图");
        req.setFiles(List.of(new MockMultipartFile("files", "a.png", "image/png", png())));
        when(redisUtils.tryAddQuota(anyString(), anyString(), anyLong(), anyLong(), anyLong())).thenReturn(false);

        assertThatThrownBy(() -> service.publish(req))
                .isInstanceOf(AppException.class)
                .hasMessage("上传内容过多，请稍后再试");
        verify(chatFileService, never()).prepare(any(), any(), any());
        verify(momentsPostMapper, never()).insert(any(MomentsPost.class));
    }

    // 文件 prepare 失败时退回已预扣的上传配额
    @Test
    void publishPrepareFailureDoesNotChargeUploadQuota() {
        PublishMomentsReq req = new PublishMomentsReq();
        req.setContent("带图");
        byte[] image = png();
        req.setFiles(List.of(new MockMultipartFile("files", "a.png", "image/png", image)));
        when(chatFileService.prepare(any(), any(), any())).thenThrow(new AppException("文件保存失败"));

        assertThatThrownBy(() -> service.publish(req))
                .isInstanceOf(AppException.class)
                .hasMessage("文件保存失败");
        verify(redisUtils).tryAddQuota(anyString(), anyString(), anyLong(), anyLong(), anyLong());
        verify(redisUtils).refundQuota(anyString(), anyString(), eq((long) image.length));
        verify(momentsPostMapper, never()).insert(any(MomentsPost.class));
    }

    // 事务回滚时退回本次朋友圈上传配额
    @Test
    void publishRollbackRefundsUploadQuota() {
        PublishMomentsReq req = new PublishMomentsReq();
        req.setContent("带图");
        byte[] image = png();
        req.setFiles(List.of(new MockMultipartFile("files", "a.png", "image/png", image)));
        ChatFileService.PreparedFile prepared = new ChatFileService.PreparedFile(
                "/tmp/a.tmp", "hash", "/tmp", "a.jpg", 1L,
                code.dream.zchat.entity.enums.FileTypeEnum.IMAGE);
        when(chatFileService.prepare(any(), any(), any())).thenReturn(prepared);
        when(momentsPostMapper.insert(any(MomentsPost.class))).thenThrow(new RuntimeException("db down"));
        doAnswer(invocation -> {
            TransactionCallback<?> callback = invocation.getArgument(0);
            org.springframework.transaction.support.TransactionSynchronizationManager.initSynchronization();
            try {
                return callback.doInTransaction(mock(TransactionStatus.class));
            } catch (RuntimeException e) {
                for (org.springframework.transaction.support.TransactionSynchronization sync :
                        org.springframework.transaction.support.TransactionSynchronizationManager.getSynchronizations()) {
                    sync.afterCompletion(org.springframework.transaction.support.TransactionSynchronization.STATUS_ROLLED_BACK);
                }
                throw e;
            } finally {
                org.springframework.transaction.support.TransactionSynchronizationManager.clearSynchronization();
            }
        }).when(transactionTemplate).execute(any());

        assertThatThrownBy(() -> service.publish(req))
                .isInstanceOf(RuntimeException.class)
                .hasMessage("db down");

        ArgumentCaptor<String> quotaKeyCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> reservationCaptor = ArgumentCaptor.forClass(String.class);
        verify(redisUtils).tryAddQuota(quotaKeyCaptor.capture(), reservationCaptor.capture(),
                eq((long) image.length), anyLong(), anyLong());
        String quotaKey = quotaKeyCaptor.getValue();
        String reservation = reservationCaptor.getValue();
        assertThat(quotaKey).startsWith("quota:upload:minute:U1");
        assertThat(reservation).startsWith(quotaKey + ":refund:");
        verify(redisUtils).refundQuota(quotaKey, reservation, image.length);
        verify(chatFileService).discard(prepared);
    }

    // 非法文件类型在扣配额之前被拒绝，不消耗上传额度
    @Test
    void invalidFileTypeDoesNotConsumeUploadQuota() {
        PublishMomentsReq req = new PublishMomentsReq();
        req.setContent("x");
        req.setFiles(List.of(new MockMultipartFile("files", "a.txt", "text/plain", new byte[]{1})));

        assertThatThrownBy(() -> service.publish(req))
                .isInstanceOf(AppException.class)
                .hasMessage("不支持的文件类型");
        verify(redisUtils, never()).tryAddQuota(anyString(), anyString(), anyLong(), anyLong(), anyLong());
        verifyNoInteractions(chatFileService);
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

    // 时间线一次批量查询点赞/评论并返回 hasMore，不再按动态逐条查库
    @Test
    void timelineLoadsBatchWithHasMore() {
        MomentsTimelineRes post = new MomentsTimelineRes();
        post.setPostId(1);
        post.setUserId("U1");
        when(momentsPostMapper.getTimeline("U1", 0, 11)).thenReturn(new java.util.ArrayList<>(List.of(post)));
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
        assertThat(res.getHasMore()).isFalse();
        verify(momentsLikeMapper, times(1)).selectTimelineLikes(anyList(), anyInt());
        verify(momentsCommentMapper, times(1)).selectTimelineComments(anyList(), anyInt());
    }

    // 多取一条判断还有下一页，返回列表截断到 pageSize
    @Test
    void timelineUsesExtraRowForHasMore() {
        List<MomentsTimelineRes> fetched = new java.util.ArrayList<>();
        for (int i = 1; i <= 11; i++) {
            MomentsTimelineRes post = new MomentsTimelineRes();
            post.setPostId(i);
            post.setUserId("U1");
            fetched.add(post);
        }
        when(momentsPostMapper.getTimeline("U1", 0, 11)).thenReturn(fetched);
        when(momentsMediaMapper.selectList(any())).thenReturn(List.of());
        when(momentsLikeMapper.selectTimelineLikes(anyList(), anyInt())).thenReturn(List.of());
        when(momentsCommentMapper.selectTimelineComments(anyList(), anyInt())).thenReturn(List.of());
        when(momentsLikeMapper.countByPostIds(anyList())).thenReturn(List.of());
        when(momentsCommentMapper.countByPostIds(anyList())).thenReturn(List.of());
        when(momentsLikeMapper.selectList(any())).thenReturn(List.of());

        PageRes<MomentsTimelineRes> res = service.getTimeline(1, 10);

        assertThat(res.getList()).hasSize(10);
        assertThat(res.getHasMore()).isTrue();
        assertThat(res.getPages()).isEqualTo(2L);
    }

    // 朋友圈支持图片/视频，其他文件类型拒绝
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

    // 单个 MP4 视频可以发布，媒体类型写为视频(2)
    @Test
    void publishSingleVideoStoresVideoMedia() {
        PublishMomentsReq req = new PublishMomentsReq();
        MockMultipartFile mp4 = new MockMultipartFile("files", "a.mp4", "video/mp4",
                "video".getBytes(StandardCharsets.UTF_8));
        req.setFiles(List.of(mp4));
        req.setContent("视频动态");
        ChatFileService.PreparedFile prepared = new ChatFileService.PreparedFile(
                "/tmp/a.tmp", "hash", "/tmp", "a.mp4", 5L, FileTypeEnum.VIDEO);
        when(chatFileService.prepare(any(), any(), any())).thenReturn(prepared);
        ChatFile saved = new ChatFile();
        saved.setId(88);
        when(chatFileService.savePrepared(prepared)).thenReturn(saved);
        when(momentsPostMapper.insert(any(MomentsPost.class))).thenAnswer(invocation -> {
            MomentsPost post = invocation.getArgument(0);
            post.setId(7);
            return 1;
        });

        try (MockedStatic<FileTools> mocked = mockStatic(FileTools.class)) {
            mocked.when(() -> FileTools.sanitizeFileName("a.mp4", 200)).thenReturn("a.mp4");
            mocked.when(() -> FileTools.validateVideoDuration("/tmp/a.tmp", 60)).thenAnswer(invocation -> null);

            MomentsPostRes res = service.publish(req);

            assertThat(res.getMediaList()).hasSize(1);
            assertThat(res.getMediaList().get(0).getMediaType()).isEqualTo(2);
            assertThat(res.getMediaList().get(0).getFileId()).isEqualTo(88);
            mocked.verify(() -> FileTools.validateVideoDuration("/tmp/a.tmp", 60));
        }
        verify(momentsMediaMapper).insert(any(MomentsMedia.class));
        verify(chatFileService).discard(prepared);
    }

    @Test
    void publishMultipleVideosRejected() {
        PublishMomentsReq req = new PublishMomentsReq();
        MockMultipartFile first = new MockMultipartFile("files", "a.mp4", "video/mp4", new byte[]{1});
        MockMultipartFile second = new MockMultipartFile("files", "b.mp4", "video/mp4", new byte[]{1});
        req.setFiles(List.of(first, second));

        assertThatThrownBy(() -> service.publish(req))
                .isInstanceOf(AppException.class)
                .hasMessage("只能上传一个视频");
        verify(chatFileService, never()).prepare(any(), any(), any());
        verify(redisUtils, never()).tryAddQuota(anyString(), anyString(), anyLong(), anyLong(), anyLong());
    }

    @Test
    void publishVideoWithImagesRejected() {
        PublishMomentsReq req = new PublishMomentsReq();
        MockMultipartFile image = new MockMultipartFile("files", "a.png", "image/png", png());
        MockMultipartFile video = new MockMultipartFile("files", "a.mp4", "video/mp4", new byte[]{1});
        req.setFiles(List.of(image, video));

        assertThatThrownBy(() -> service.publish(req))
                .isInstanceOf(AppException.class)
                .hasMessage("图片和视频不能同时发布");
        verify(chatFileService, never()).prepare(any(), any(), any());
        verify(redisUtils, never()).tryAddQuota(anyString(), anyString(), anyLong(), anyLong(), anyLong());
    }

    @Test
    void publishOverlongVideoRefundsQuotaAndDiscardsTempFile() {
        PublishMomentsReq req = new PublishMomentsReq();
        MockMultipartFile mp4 = new MockMultipartFile("files", "a.mp4", "video/mp4", new byte[]{1});
        req.setFiles(List.of(mp4));
        ChatFileService.PreparedFile prepared = new ChatFileService.PreparedFile(
                "/tmp/a.tmp", "hash", "/tmp", "a.mp4", 1L, FileTypeEnum.VIDEO);
        when(chatFileService.prepare(any(), any(), any())).thenReturn(prepared);

        try (MockedStatic<FileTools> mocked = mockStatic(FileTools.class)) {
            mocked.when(() -> FileTools.sanitizeFileName("a.mp4", 200)).thenReturn("a.mp4");
            mocked.when(() -> FileTools.validateVideoDuration("/tmp/a.tmp", 60))
                    .thenThrow(new AppException("视频时长不能超过60秒"));

            assertThatThrownBy(() -> service.publish(req))
                    .isInstanceOf(AppException.class)
                    .hasMessage("视频时长不能超过60秒");
        }
        verify(redisUtils).refundQuota(anyString(), anyString(), eq(1L));
        verify(chatFileService).discard(prepared);
        verify(momentsPostMapper, never()).insert(any(MomentsPost.class));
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

    private void initMomentsTableInfo() {
        org.apache.ibatis.builder.MapperBuilderAssistant assistant =
                new org.apache.ibatis.builder.MapperBuilderAssistant(
                        new com.baomidou.mybatisplus.core.MybatisConfiguration(), "");
        com.baomidou.mybatisplus.core.metadata.TableInfoHelper.initTableInfo(assistant, MomentsPost.class);
        com.baomidou.mybatisplus.core.metadata.TableInfoHelper.initTableInfo(assistant, MomentsMedia.class);
        com.baomidou.mybatisplus.core.metadata.TableInfoHelper.initTableInfo(assistant, MomentsLike.class);
        com.baomidou.mybatisplus.core.metadata.TableInfoHelper.initTableInfo(assistant, MomentsComment.class);
    }

    @Test
    void deletePostSoftDeletesAndCleansRelations() {
        initMomentsTableInfo();
        MomentsPost post = new MomentsPost();
        post.setId(3);
        post.setUserId("U1");
        post.setStatus(0);
        when(momentsPostMapper.selectByIdForUpdate(3)).thenReturn(post);
        MomentsMedia media = new MomentsMedia();
        media.setPostId(3);
        media.setFileId(7001);
        when(momentsMediaMapper.selectList(any())).thenReturn(List.of(media));

        service.deletePost(3, "U1");

        ArgumentCaptor<MomentsPost> captor = ArgumentCaptor.forClass(MomentsPost.class);
        verify(momentsPostMapper).updateById(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo(-1);
        verify(momentsMediaMapper).delete(any());
        verify(momentsLikeMapper).delete(any());
        verify(momentsCommentMapper).update(org.mockito.ArgumentMatchers.isNull(), any());
    }

    @Test
    void deletePostByNonOwnerRejected() {
        initMomentsTableInfo();
        MomentsPost post = new MomentsPost();
        post.setId(3);
        post.setUserId("U2");
        post.setStatus(0);
        when(momentsPostMapper.selectByIdForUpdate(3)).thenReturn(post);

        assertThatThrownBy(() -> service.deletePost(3, "U1"))
                .isInstanceOf(AppException.class)
                .hasMessage("无权限删除此动态");
        verify(momentsPostMapper, never()).updateById(any(MomentsPost.class));
        verify(momentsMediaMapper, never()).delete(any());
    }

    @Test
    void deletePostMissingOrDeletedRejected() {
        initMomentsTableInfo();
        when(momentsPostMapper.selectByIdForUpdate(3)).thenReturn(null);
        assertThatThrownBy(() -> service.deletePost(3, "U1"))
                .isInstanceOf(AppException.class)
                .hasMessage("动态不存在");

        MomentsPost deleted = new MomentsPost();
        deleted.setId(4);
        deleted.setUserId("U1");
        deleted.setStatus(-1);
        when(momentsPostMapper.selectByIdForUpdate(4)).thenReturn(deleted);
        assertThatThrownBy(() -> service.deletePost(4, "U1"))
                .isInstanceOf(AppException.class)
                .hasMessage("动态不存在");
        verify(momentsPostMapper, never()).updateById(any(MomentsPost.class));
    }
}
