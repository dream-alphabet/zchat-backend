package code.dream.zchat.controller;

import code.dream.zchat.config.AppConfigProperties;
import code.dream.zchat.entity.enums.ContactPermissionEnum;
import code.dream.zchat.entity.enums.UserContactStatusEnum;
import code.dream.zchat.entity.po.UserContact;
import code.dream.zchat.mapper.ChatFavoriteMapper;
import code.dream.zchat.mapper.ChatMessageMapper;
import code.dream.zchat.mapper.GroupFileMapper;
import code.dream.zchat.mapper.MomentsPostMapper;
import code.dream.zchat.mapper.UserContactMapper;
import code.dream.zchat.utils.RedisUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class FileControllerTest {

    @Mock
    RedisUtils redisUtils;
    @Mock
    ChatMessageMapper chatMessageMapper;
    @Mock
    MomentsPostMapper momentsPostMapper;
    @Mock
    UserContactMapper userContactMapper;
    @Mock
    AppConfigProperties appConfigProperties;
    @Mock
    ChatFavoriteMapper chatFavoriteMapper;
    @Mock
    GroupFileMapper groupFileMapper;

    FileController controller;

    @BeforeEach
    void setUp() throws Exception {
        // 清空 FileController 的静态缓存，避免用例之间互相污染
        org.springframework.test.util.ReflectionTestUtils.invokeMethod(FileController.class, "clearAccessCache");
        controller = new FileController(redisUtils, chatMessageMapper,
                momentsPostMapper, userContactMapper, appConfigProperties, chatFavoriteMapper, groupFileMapper);
    }

    // 头像登录即可访问；消息文件只允许会话参与者访问
    @Test
    void messageFileRequiresSessionMember() {
        assertThat(controller.canAccess("avatar", "U1.jpg", "U1")).isTrue();
        when(chatMessageMapper.countDirectFileAccess(10, "U1")).thenReturn(1);
        when(chatMessageMapper.countDirectFileAccess(10, "U2")).thenReturn(0);
        when(chatMessageMapper.countSnapshotFileAccess(10, "U2")).thenReturn(0);
        assertThat(controller.canAccess("messages", "10.jpg", "U1")).isTrue();
        assertThat(controller.canAccess("messages", "10", "U1")).isTrue();
        assertThat(controller.canAccess("messages", "10.jpg", "U2")).isFalse();
        // 路径穿越/未知目录拒绝
        assertThat(controller.canAccess("messages", "../avatar/U1.jpg", "U1")).isFalse();
        assertThat(controller.canAccess("secret", "1.txt", "U1")).isFalse();
    }

    // 权限变更后 evictUser 要同时清掉 accessCache 与两个倒排索引里的引用
    @Test
    void evictUserClearsCacheAndIndexes() {
        when(chatMessageMapper.countDirectFileAccess(10, "U1")).thenReturn(1);
        controller.canAccessCached("messages", "10.jpg", "U1");
        controller.canAccessCached("messages", "11.jpg", "U1");

        FileController.evictUser("U1");

        // 清完后重新判权会再次走 canAccess（SQL 再查一次）
        when(chatMessageMapper.countDirectFileAccess(10, "U1")).thenReturn(0);
        assertThat(controller.canAccessCached("messages", "10.jpg", "U1")).isFalse();
        verify(chatMessageMapper, atLeastOnce()).countDirectFileAccess(10, "U1");
    }

    // 消息撤回后 evictFile 要同时清掉 accessCache 与两个倒排索引里的引用
    @Test
    void evictFileClearsCacheAndIndexes() {
        when(chatMessageMapper.countDirectFileAccess(12, "U1")).thenReturn(1);
        controller.canAccessCached("messages", "12.jpg", "U1");

        FileController.evictFile(12);

        when(chatMessageMapper.countDirectFileAccess(12, "U1")).thenReturn(0);
        assertThat(controller.canAccessCached("messages", "12.jpg", "U1")).isFalse();
        verify(chatMessageMapper, atLeastOnce()).countDirectFileAccess(12, "U1");
    }

    @Test
    void cacheEvictionAndExpiryRemoveEmptyIndexEntries() {
        when(chatMessageMapper.countDirectFileAccess(21, "U1")).thenReturn(1);
        controller.canAccessCached("messages", "21.jpg", "U1");
        FileController.evictUser("U1");
        Map<Integer, ?> fileIndex = (Map<Integer, ?>) org.springframework.test.util.ReflectionTestUtils
                .getField(FileController.class, "FILE_KEYS");
        assertThat(fileIndex).isEmpty();

        when(chatMessageMapper.countDirectFileAccess(22, "U2")).thenReturn(1);
        controller.canAccessCached("messages", "22.jpg", "U2");
        FileController.evictFile(22);
        Map<?, ?> userIndex = (Map<?, ?>) org.springframework.test.util.ReflectionTestUtils
                .getField(FileController.class, "USER_KEYS");
        assertThat(userIndex).isEmpty();

        when(chatMessageMapper.countDirectFileAccess(23, "U3")).thenReturn(1);
        controller.canAccessCached("messages", "23.jpg", "U3");
        Map<String, Long> cache = (Map<String, Long>) org.springframework.test.util.ReflectionTestUtils
                .getField(FileController.class, "accessCache");
        cache.put("U3|messages|23.jpg", 1L);
        when(chatMessageMapper.countDirectFileAccess(23, "U3")).thenReturn(0);
        assertThat(controller.canAccessCached("messages", "23.jpg", "U3")).isFalse();
        fileIndex = (Map<Integer, ?>) org.springframework.test.util.ReflectionTestUtils
                .getField(FileController.class, "FILE_KEYS");
        assertThat(fileIndex).doesNotContainKey(23);
    }

    // 直接文件消息不可访问时，再查已校验聊天记录快照里的文件
    @Test
    void snapshotFileRequiresVerifiedMarkerAndSessionMember() {
        when(chatMessageMapper.countDirectFileAccess(11, "U2")).thenReturn(0);
        when(chatMessageMapper.countSnapshotFileAccess(11, "U2")).thenReturn(1);

        assertThat(controller.canAccess("messages", "11.jpg", "U2")).isTrue();
    }

    // 已清空会话/删除好友后，收藏快照里的文件仍可访问；原消息撤回导致的失效由 SQL 判定为 0
    @Test
    void favoriteSnapshotFileGrantsAccess() {
        when(chatMessageMapper.countDirectFileAccess(12, "U2")).thenReturn(0);
        when(chatMessageMapper.countSnapshotFileAccess(12, "U2")).thenReturn(0);
        when(chatFavoriteMapper.countFileAccess(12, "U2")).thenReturn(1);

        assertThat(controller.canAccess("messages", "12.jpg", "U2")).isTrue();
        assertThat(controller.canAccess("messages", "12_cover.jpg", "U2")).isTrue();
    }

    // 朋友圈媒体通过单条 SQL 判权：非好友拒绝、作者可见
    @Test
    void momentsMediaRequiresFriendAndVisibility() {
        when(momentsPostMapper.countAccessibleMomentsFile(20, "U9")).thenReturn(0);
        when(momentsPostMapper.countAccessibleMomentsFile(20, "U1")).thenReturn(1);

        assertThat(controller.canAccess("moments", "20.jpg", "U9")).isFalse();
        assertThat(controller.canAccess("moments", "20.jpg", "U1")).isTrue();
    }

    // 朋友圈背景仅本人和好友可访问，对方设置仅聊天后不可访问
    @Test
    void momentsBackgroundRequiresFriend() {
        UserContact friend = new UserContact();
        friend.setUserId("U2");
        friend.setContactId("U1");
        friend.setContactType(0);
        friend.setStatus(UserContactStatusEnum.FRIEND.getStatus());
        UserContact reverse = new UserContact();
        reverse.setUserId("U1");
        reverse.setContactId("U2");
        reverse.setContactType(0);
        reverse.setStatus(UserContactStatusEnum.FRIEND.getStatus());
        when(userContactMapper.findByUserIdAndContactId("U2", "U1")).thenReturn(friend);
        when(userContactMapper.findByUserIdAndContactId("U1", "U2")).thenReturn(reverse);

        assertThat(controller.canAccess("moments_background", "U1.jpg", "U1")).isTrue();
        assertThat(controller.canAccess("moments_background", "U1.jpg", "U2")).isTrue();
        when(userContactMapper.findByUserIdAndContactId("U3", "U1")).thenReturn(null);
        assertThat(controller.canAccess("moments_background", "U1.jpg", "U3")).isFalse();
        reverse.setPermission(ContactPermissionEnum.ONLY_CHAT.getPermission());
        assertThat(controller.canAccess("moments_background", "U1.jpg", "U2")).isFalse();
    }

    // 群文件实时校验成员身份，每次请求都回源，保证退群/解散后立即失效
    @Test
    void groupFileAccessIsLiveAndBypassesCache() {
        when(groupFileMapper.countFileAccess(30, "U1")).thenReturn(1, 0);

        assertThat(controller.canAccessCached("group_files", "30.jpg", "U1")).isTrue();
        assertThat(controller.canAccessCached("group_files", "30.jpg", "U1")).isFalse();
        verify(groupFileMapper, org.mockito.Mockito.times(2)).countFileAccess(30, "U1");
        assertThat(controller.canAccess("group_files", "30", "U2")).isFalse();
    }
}
