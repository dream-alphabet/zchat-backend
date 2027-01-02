package code.dream.zchat.controller;

import code.dream.zchat.entity.po.User;
import code.dream.zchat.entity.res.common.PageRes;
import code.dream.zchat.entity.res.common.Result;
import code.dream.zchat.entity.res.moments.MomentsCommentRes;
import code.dream.zchat.service.IMomentsCommentService;
import code.dream.zchat.service.IMomentsLikeService;
import code.dream.zchat.service.IMomentsPostService;
import code.dream.zchat.utils.UserContextUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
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

    MomentsController controller;

    @BeforeEach
    void setUp() {
        controller = new MomentsController(momentsPostService, momentsLikeService, momentsCommentService);
        User user = new User();
        user.setUserId("U1");
        UserContextUtils.setUser(user);
    }

    @AfterEach
    void tearDown() {
        UserContextUtils.removeUser();
    }

    @Test
    void getCommentsDelegatesToService() {
        when(momentsCommentService.getCommentList(1, "U1", 1, 50)).thenReturn(new PageRes<MomentsCommentRes>());

        Result<PageRes<MomentsCommentRes>> result = controller.getComments(1, 1, 50);

        assertThat(result).isNotNull();
        verify(momentsCommentService).getCommentList(1, "U1", 1, 50);
    }

    @Test
    void deletePostDelegatesOwner() {
        Result<Boolean> result = controller.deletePost(3);

        assertThat(result).isNotNull();
        verify(momentsPostService).deletePost(3, "U1");
    }
}
