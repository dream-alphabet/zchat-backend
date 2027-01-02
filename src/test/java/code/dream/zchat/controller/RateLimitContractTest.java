package code.dream.zchat.controller;

import code.dream.zchat.interceptor.RateLimit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;

class RateLimitContractTest {

    private record Expectation(Class<?> controller, String method, String action,
                               int limit, RateLimit.Principal principal, String message) {
    }

    private static final String DEFAULT_MESSAGE = "操作过于频繁，请稍后再试";

    @Test
    void controllerMethodsKeepExpectedRateLimitAnnotations() {
        List<Expectation> expectations = List.of(
                new Expectation(ChatController.class, "getSessionList", "chat:sessions", 60, RateLimit.Principal.USER, DEFAULT_MESSAGE),
                new Expectation(ChatController.class, "syncUnread", "chat:unread", 60, RateLimit.Principal.USER, DEFAULT_MESSAGE),
                new Expectation(ChatController.class, "getMessageList", "chat:message", 60, RateLimit.Principal.USER, DEFAULT_MESSAGE),
                new Expectation(ChatController.class, "search", "chat:search", 60, RateLimit.Principal.USER, DEFAULT_MESSAGE),
                new Expectation(ChatController.class, "getMsgPageNum", "chat:pageNum", 60, RateLimit.Principal.USER, DEFAULT_MESSAGE),
                new Expectation(ContactController.class, "searchExist", "contact", 60, RateLimit.Principal.USER, DEFAULT_MESSAGE),
                new Expectation(ContactController.class, "getContactInfo", "contact", 60, RateLimit.Principal.USER, DEFAULT_MESSAGE),
                new Expectation(ContactController.class, "sendApply", "contact:apply", 20, RateLimit.Principal.USER, DEFAULT_MESSAGE),
                new Expectation(ContactController.class, "getApplyList", "contact", 60, RateLimit.Principal.USER, DEFAULT_MESSAGE),
                new Expectation(ContactController.class, "getContactList", "contact", 60, RateLimit.Principal.USER, DEFAULT_MESSAGE),
                new Expectation(ContactController.class, "searchContact", "contact", 60, RateLimit.Principal.USER, DEFAULT_MESSAGE),
                new Expectation(GroupController.class, "createGroup", "group:create", 5, RateLimit.Principal.USER,
                        "创建群聊过于频繁，请稍后再试"),
                new Expectation(GroupController.class, "getGroupSettings", "group:query", 60, RateLimit.Principal.USER, DEFAULT_MESSAGE),
                new Expectation(GroupController.class, "searchMember", "group:query", 60, RateLimit.Principal.USER, DEFAULT_MESSAGE),
                new Expectation(GroupController.class, "update", "group:update", 10, RateLimit.Principal.USER, DEFAULT_MESSAGE),
                new Expectation(MomentsController.class, "publish", "moments:publish", 10, RateLimit.Principal.USER,
                        "发布过于频繁，请稍后再试"),
                new Expectation(MomentsController.class, "updateBackground", "moments:background", 10, RateLimit.Principal.USER, DEFAULT_MESSAGE),
                new Expectation(MomentsController.class, "getTimeline", "moments:timeline", 60, RateLimit.Principal.USER, DEFAULT_MESSAGE),
                new Expectation(MomentsController.class, "getUserTimeline", "moments:timeline", 60, RateLimit.Principal.USER, DEFAULT_MESSAGE),
                new Expectation(MomentsController.class, "toggleLike", "moments:like", 60, RateLimit.Principal.USER, DEFAULT_MESSAGE),
                new Expectation(MomentsController.class, "getComments", "moments:comments", 60, RateLimit.Principal.USER, DEFAULT_MESSAGE),
                new Expectation(MomentsController.class, "addComment", "moments:comment", 30, RateLimit.Principal.USER,
                        "评论过于频繁，请稍后再试"),
                new Expectation(UserController.class, "getCaptcha", "captcha", 60, RateLimit.Principal.CLIENT_IP, DEFAULT_MESSAGE),
                new Expectation(UserController.class, "register", "register", 10, RateLimit.Principal.CLIENT_IP, DEFAULT_MESSAGE),
                new Expectation(UserController.class, "login", "login", 20, RateLimit.Principal.CLIENT_IP, DEFAULT_MESSAGE),
                new Expectation(UserController.class, "updateAvatar", "user:avatar", 10, RateLimit.Principal.USER, DEFAULT_MESSAGE)
        );

        for (Expectation expectation : expectations) {
            RateLimit actual = findMethod(expectation.controller(), expectation.method())
                    .getAnnotation(RateLimit.class);
            String label = expectation.controller().getSimpleName() + "." + expectation.method();
            assertThat(actual).as(label + " @RateLimit").isNotNull();
            assertThat(actual.action()).as(label + " action").isEqualTo(expectation.action());
            assertThat(actual.limit()).as(label + " limit").isEqualTo(expectation.limit());
            assertThat(actual.windowSeconds()).as(label + " windowSeconds").isEqualTo(60);
            assertThat(actual.principal()).as(label + " principal").isEqualTo(expectation.principal());
            assertThat(actual.message()).as(label + " message").isEqualTo(expectation.message());
        }
    }

    @Test
    void everyControllerEndpointHasRateLimitOrExplicitAllowlist() throws Exception {
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(RestController.class));
        Set<String> allowlist = Set.of("ChatController#send", "ChatController#share");
        Set<String> missing = new TreeSet<>();
        for (BeanDefinition definition : scanner.findCandidateComponents("code.dream.zchat.controller")) {
            Class<?> controller = Class.forName(definition.getBeanClassName());
            for (Method method : controller.getDeclaredMethods()) {
                if (AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping.class) == null) {
                    continue;
                }
                if (method.getAnnotation(RateLimit.class) != null) {
                    continue;
                }
                String key = controller.getSimpleName() + "#" + method.getName();
                if (!allowlist.contains(key)) {
                    missing.add(key);
                }
            }
        }
        assertThat(missing).as("未限流端点（使用私有限流时请显式加入白名单）").isEmpty();
    }

    private Method findMethod(Class<?> controller, String name) {
        return Arrays.stream(controller.getDeclaredMethods())
                .filter(method -> method.getName().equals(name))
                .findFirst()
                .orElseThrow(() -> new AssertionError("找不到方法: " + controller.getSimpleName() + "." + name));
    }
}
