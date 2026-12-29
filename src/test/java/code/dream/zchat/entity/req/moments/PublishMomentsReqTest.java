package code.dream.zchat.entity.req.moments;

import org.junit.jupiter.api.Test;

import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

class PublishMomentsReqTest {

    private String ids(int count) {
        return IntStream.range(0, count)
                .mapToObj(i -> "\"U" + i + "\"")
                .collect(Collectors.joining(",", "[", "]"));
    }

    // visibleUsers 列表数量限制 1000
    @Test
    void visibleUsersCountLimited() {
        PublishMomentsReq req = new PublishMomentsReq();
        req.setVisibleType(2);
        req.setVisibleUsers(ids(1));
        assertThat(req.isValidVisibleUsers()).isTrue();

        req.setVisibleUsers(ids(1000));
        assertThat(req.isValidVisibleUsers()).isTrue();

        req.setVisibleUsers(ids(1001));
        assertThat(req.isValidVisibleUsers()).isFalse();
    }

    // visibleUsers 字符串本身也有长度上限，避免校验器先解析超大 JSON
    @Test
    void visibleUsersLengthLimited() {
        PublishMomentsReq req = new PublishMomentsReq();
        req.setVisibleType(2);
        req.setVisibleUsers("x".repeat(20001));
        assertThat(req.isValidVisibleUsers()).isFalse();
    }
}
