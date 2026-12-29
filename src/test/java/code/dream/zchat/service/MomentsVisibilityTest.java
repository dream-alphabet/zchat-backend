package code.dream.zchat.service;

import code.dream.zchat.entity.po.MomentsPost;
import code.dream.zchat.entity.po.UserContact;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class MomentsVisibilityTest {

    private MomentsPost post(int visibleType, String visibleUsers, String userId) {
        MomentsPost post = new MomentsPost();
        post.setUserId(userId);
        post.setVisibleType(visibleType);
        post.setVisibleUsers(visibleUsers);
        post.setStatus(0);
        return post;
    }

    @Test
    void publicPostVisibleToAll() {
        assertThat(MomentsVisibility.canView(post(0, null, "U1"), "U2")).isTrue();
    }

    @Test
    void privatePostOnlyOwner() {
        assertThat(MomentsVisibility.canView(post(1, null, "U1"), "U1")).isTrue();
        assertThat(MomentsVisibility.canView(post(1, null, "U1"), "U2")).isFalse();
    }

    @Test
    void includeListOnlyListed() {
        MomentsPost p = post(2, "[\"U2\"]", "U1");
        assertThat(MomentsVisibility.canView(p, "U2")).isTrue();
        assertThat(MomentsVisibility.canView(p, "U3")).isFalse();
    }

    @Test
    void excludeListHidesListed() {
        MomentsPost p = post(3, "[\"U2\"]", "U1");
        assertThat(MomentsVisibility.canView(p, "U2")).isFalse();
        assertThat(MomentsVisibility.canView(p, "U3")).isTrue();
    }

    @Test
    void deletedOrMissingPostHidden() {
        assertThat(MomentsVisibility.canView(null, "U1")).isFalse();
        MomentsPost p = post(0, null, "U1");
        p.setStatus(-1);
        assertThat(MomentsVisibility.canView(p, "U1")).isFalse();
    }

    @Test
    void ownerAlwaysSeesOwnPartialPost() {
        MomentsPost p = post(2, "[\"U2\"]", "U1");
        assertThat(MomentsVisibility.canView(p, "U1")).isTrue();
    }

    @Test
    void invalidVisibleUsersJsonIsSafe() {
        MomentsPost p = post(2, "not-json", "U1");
        assertThat(MomentsVisibility.canView(p, "U2")).isFalse();
    }

    private UserContact contact(String userId, String contactId, int status, int permission) {
        UserContact c = new UserContact();
        c.setUserId(userId);
        c.setContactId(contactId);
        c.setContactType(0);
        c.setStatus(status);
        c.setPermission(permission);
        return c;
    }

    @Test
    void friendCanInteractWithPublicPost() {
        UserContact friend = contact("U2", "U1", 1, 0);
        UserContact reverse = contact("U1", "U2", 1, 0);
        assertThat(MomentsVisibility.canInteract(post(0, null, "U1"), "U2", friend, reverse)).isTrue();
    }

    @Test
    void strangerAndOnlyChatCannotInteract() {
        MomentsPost p = post(0, null, "U1");
        assertThat(MomentsVisibility.canInteract(p, "U2", null, null)).isFalse();
        UserContact friend = contact("U2", "U1", 1, 0);
        UserContact onlyChat = contact("U1", "U2", 1, 1);
        assertThat(MomentsVisibility.canInteract(p, "U2", friend, onlyChat)).isFalse();
        // 作者本人始终可互动
        assertThat(MomentsVisibility.canInteract(p, "U1", null, null)).isTrue();
    }
}
