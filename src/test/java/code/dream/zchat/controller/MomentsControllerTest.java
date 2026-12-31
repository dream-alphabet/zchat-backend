package code.dream.zchat.controller;

import code.dream.zchat.entity.po.User;
import code.dream.zchat.entity.res.common.PageRes;
import code.dream.zchat.entity.res.common.Result;
import code.dream.zchat.entity.res.moments.MomentsCommentRes;
import code.dream.zchat.exception.AppException;
import code.dream.zchat.service.IMomentsCommentService;
import code.dream.zchat.service.IMomentsLikeService;
import code.dream.zchat.service.IMomentsPostService;
import code.dream.zchat.utils.RedisUtils;
import code.dream.zchat.utils.UserContextUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MomentsControllerTest {

    @Mock
    IMomentsPostService momentsPostService;
    @Mock
    IMomentsLikeService momentsLikeService;
    @Mock
    IMomentsCommentService momentsCommentService;
    @Mock
    RedisUtils redisUtils;

    MomentsController controller;

    @BeforeEach
    void setUp() {
        controller = new MomentsController(momentsPostService, momentsLikeService, momentsCommentService, redisUtils);
        User user = new User();
        user.setUserId("U1");
        UserContextUtils.setUser(user);
    }

    @AfterEach
    void tearDown() {
        UserContextUtils.removeUser();
    }

    // 评论列表超过每分钟 60 次直接拒绝，不查库
    @Test
    void getCommentsRejectedWhenRateLimited() {
        when(redisUtils.tryInc("rate:moments:comments:U1", 60, 60)).thenReturn(false);

        assertThatThrownBy(() -> controller.getComments(1, 1, 50))
                .isInstanceOf(AppException.class)
                .hasMessage("操作过于频繁，请稍后再试");
        verify(momentsCommentService, never()).getCommentList(1, "U1", 1, 50);
    }

    // 限流通过时正常返回评论列表
    @Test
    void getCommentsAllowedWithinRateLimit() {
        when(redisUtils.tryInc("rate:moments:comments:U1", 60, 60)).thenReturn(true);
        when(momentsCommentService.getCommentList(1, "U1", 1, 50)).thenReturn(new PageRes<MomentsCommentRes>());

        Result<PageRes<MomentsCommentRes>> result = controller.getComments(1, 1, 50);

        assertThat(result).isNotNull();
        verify(momentsCommentService).getCommentList(1, "U1", 1, 50);
    }
}
