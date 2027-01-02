package code.dream.zchat.controller;

import cn.hutool.json.JSONUtil;
import code.dream.zchat.config.AppConfigProperties;
import code.dream.zchat.entity.enums.ContactPermissionEnum;
import code.dream.zchat.entity.enums.UserContactStatusEnum;
import code.dream.zchat.entity.po.User;
import code.dream.zchat.entity.po.UserContact;
import code.dream.zchat.exception.UnauthorizedException;
import code.dream.zchat.interceptor.AllowPass;
import code.dream.zchat.interceptor.RateLimit;
import code.dream.zchat.mapper.ChatFavoriteMapper;
import code.dream.zchat.mapper.ChatMessageMapper;
import code.dream.zchat.mapper.GroupFileMapper;
import code.dream.zchat.mapper.MomentsPostMapper;
import code.dream.zchat.mapper.UserContactMapper;
import code.dream.zchat.utils.RedisUtils;
import code.dream.zchat.utils.StringTools;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.MediaTypeFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 鉴权文件访问：/files/** 由 nginx 转发到 /file/**，需登录 token 且校验资源归属
 */
@RestController
@RequiredArgsConstructor
public class FileController {
    private static final Pattern SAFE_NAME = Pattern.compile("^[A-Za-z0-9_]+(\\.[A-Za-z0-9]+)?$");
    private static final Pattern LEADING_ID = Pattern.compile("^(\\d+)(?:_cover)?(?:\\.|$)");
    // 热点图片/视频封面会重复请求，成功判权结果短缓存 10 秒，减少重复 SQL
    private static final long ACCESS_CACHE_TTL_MS = 10_000L;
    // 仅这些媒体扩展名允许浏览器内联展示；其余（如 .html/.svg）一律作为附件下载，避免同源脚本执行
    private static final java.util.Set<String> INLINE_EXTS = java.util.Set.of(
            "jpg", "jpeg", "png", "gif", "webp", "bmp", "mp4");
    // key = userId|folder|name，同时建两个倒排索引，evict 时按索引清理，避免全量扫描
    private static final ConcurrentHashMap<String, Long> accessCache = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, java.util.Set<String>> USER_KEYS = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Integer, java.util.Set<String>> FILE_KEYS = new ConcurrentHashMap<>();

    // 关系/权限变更后清理该用户的文件鉴权缓存
    public static void evictUser(String userId) {
        if (userId == null) {
            return;
        }
        java.util.Set<String> keys = USER_KEYS.remove(userId);
        if (keys == null) {
            return;
        }
        for (String key : keys) {
            accessCache.remove(key);
        }
        removeFromIndexes(keys);
    }

    // 消息撤回后清理该文件的所有用户鉴权缓存（含视频封面别名）
    public static void evictFile(int fileId) {
        java.util.Set<String> keys = FILE_KEYS.remove(fileId);
        if (keys == null) {
            return;
        }
        for (String key : keys) {
            accessCache.remove(key);
        }
        removeFromIndexes(keys);
    }

    private static void clearAccessCache() {
        accessCache.clear();
        USER_KEYS.clear();
        FILE_KEYS.clear();
    }

    private final RedisUtils redisUtils;
    private final ChatMessageMapper chatMessageMapper;
    private final MomentsPostMapper momentsPostMapper;
    private final UserContactMapper userContactMapper;
    private final AppConfigProperties appConfigProperties;
    private final ChatFavoriteMapper chatFavoriteMapper;
    private final GroupFileMapper groupFileMapper;

    @AllowPass
    @GetMapping("/file/{folder}/{name}")
    @RateLimit(action = "file:download", limit = 600, principal = RateLimit.Principal.CLIENT_IP)
    public ResponseEntity<Resource> getFile(@PathVariable("folder") String folder,
                                            @PathVariable("name") String name,
                                            @RequestParam(value = "token", required = false) String token,
                                            @RequestHeader(value = "token", required = false) String headerToken) {
        String effectiveToken = StringTools.isEmpty(token) ? headerToken : token;
        if (StringTools.isEmpty(effectiveToken)) {
            throw new UnauthorizedException();
        }
        String userInfo = redisUtils.getUserInfo(effectiveToken);
        if (StringTools.isEmpty(userInfo)) {
            throw new UnauthorizedException();
        }
        String userId;
        try {
            userId = JSONUtil.toBean(userInfo, User.class).getUserId();
        } catch (Exception e) {
            throw new UnauthorizedException();
        }
        if (!SAFE_NAME.matcher(name).matches()) {
            return ResponseEntity.notFound().build();
        }
        if (StringTools.isEmpty(userId) || !canAccessCached(folder, name, userId)) {
            return ResponseEntity.notFound().build();
        }
        try {
            File root = new File(appConfigProperties.getFileFolder()).getCanonicalFile();
            File file = new File(new File(root, folder), name).getCanonicalFile();
            if (!file.getPath().startsWith(root.getPath() + File.separator) || !file.isFile()) {
                return ResponseEntity.notFound().build();
            }
            int dot = name.lastIndexOf('.');
            String ext = dot == -1 ? "" : name.substring(dot + 1).toLowerCase();
            boolean inline = INLINE_EXTS.contains(ext);
            HttpHeaders headers = new HttpHeaders();
            if (inline) {
                headers.setContentType(MediaTypeFactory.getMediaType(name)
                        .orElse(MediaType.APPLICATION_OCTET_STREAM));
            } else {
                headers.setContentType(MediaType.APPLICATION_OCTET_STREAM);
                headers.setContentDisposition(ContentDisposition.attachment().filename(name).build());
            }
            return ResponseEntity.ok().headers(headers).body(new FileSystemResource(file));
        } catch (IOException e) {
            return ResponseEntity.notFound().build();
        }
    }

    // 头像无需缓存；背景/消息/朋友圈媒体按用户+文件夹+文件名缓存成功判权结果
    boolean canAccessCached(String folder, String name, String userId) {
        if ("avatar".equals(folder)) {
            return true;
        }
        // 群成员身份可能随时变化，不走 10 秒缓存
        if (code.dream.zchat.constants.Constants.GROUP_FILE_FOLDER.equals(folder)) {
            return canAccess(folder, name, userId);
        }
        String key = userId + "|" + folder + "|" + name;
        long now = System.currentTimeMillis();
        Long expireAt = accessCache.get(key);
        if (expireAt != null) {
            if (expireAt > now) {
                return true;
            }
            accessCache.remove(key);
            removeFromIndexes(java.util.List.of(key));
        }
        boolean allowed = canAccess(folder, name, userId);
        if (allowed) {
            // 先清理过期项，仍超限时淘汰最早到期的 1000 条，避免全清导致所有请求同时回源数据库
            if (accessCache.size() > 5000) {
                java.util.List<String> evicted = new java.util.ArrayList<>();
                accessCache.entrySet().removeIf(e -> {
                    if (e.getValue() <= now) {
                        evicted.add(e.getKey());
                        return true;
                    }
                    return false;
                });
                if (accessCache.size() > 5000) {
                    java.util.List<java.util.Map.Entry<String, Long>> entries =
                            new java.util.ArrayList<>(accessCache.entrySet());
                    entries.sort(java.util.Comparator.comparingLong(java.util.Map.Entry::getValue));
                    int removeCount = Math.min(1000, entries.size() - 4000);
                    for (int i = 0; i < removeCount; i++) {
                        java.util.Map.Entry<String, Long> entry = entries.get(i);
                        if (accessCache.remove(entry.getKey(), entry.getValue())) {
                            evicted.add(entry.getKey());
                        }
                    }
                }
                if (!evicted.isEmpty()) {
                    // 只移除被真正删掉的 key，避免全量 retainAll 扫描整个倒排索引
                    removeFromIndexes(evicted);
                }
            }
            accessCache.put(key, now + ACCESS_CACHE_TTL_MS);
            USER_KEYS.computeIfAbsent(userId, k -> ConcurrentHashMap.newKeySet()).add(key);
            Integer fileId = parseFileId(name);
            if (fileId != null) {
                FILE_KEYS.computeIfAbsent(fileId, k -> ConcurrentHashMap.newKeySet()).add(key);
            }
        }
        return allowed;
    }

    private static void removeFromIndexes(java.util.Collection<String> keys) {
        for (String key : keys) {
            int first = key.indexOf('|');
            int second = first < 0 ? -1 : key.indexOf('|', first + 1);
            if (first <= 0 || second <= 0) {
                continue;
            }
            String userId = key.substring(0, first);
            USER_KEYS.computeIfPresent(userId, (k, userKeys) -> {
                userKeys.remove(key);
                return userKeys.isEmpty() ? null : userKeys;
            });
            Integer fileId = parseFileId(key.substring(second + 1));
            if (fileId != null) {
                FILE_KEYS.computeIfPresent(fileId, (k, fileKeys) -> {
                    fileKeys.remove(key);
                    return fileKeys.isEmpty() ? null : fileKeys;
                });
            }
        }
    }

    private static Integer parseFileId(String name) {
        Matcher matcher = LEADING_ID.matcher(name);
        if (!matcher.find()) {
            return null;
        }
        try {
            return Integer.parseInt(matcher.group(1));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * 文件夹与文件访问权限：头像/背景登录即可；消息文件要求用户在该消息会话里；朋友圈媒体要求好友且可见
     */
    boolean canAccess(String folder, String name, String userId) {
        if (StringTools.isEmpty(folder) || StringTools.isEmpty(name) || StringTools.isEmpty(userId)) {
            return false;
        }
        if ("avatar".equals(folder)) {
            return true;
        }
        if ("moments_background".equals(folder)) {
            return canAccessBackground(name, userId);
        }
        if (!"messages".equals(folder) && !"moments".equals(folder)
                && !code.dream.zchat.constants.Constants.GROUP_FILE_FOLDER.equals(folder)) {
            return false;
        }
        Integer fileId = parseFileId(name);
        if (fileId == null) {
            return false;
        }
        if ("messages".equals(folder)) {
            return chatMessageMapper.countDirectFileAccess(fileId, userId) > 0
                    || chatMessageMapper.countSnapshotFileAccess(fileId, userId) > 0
                    || chatFavoriteMapper.countFileAccess(fileId, userId) > 0;
        }
        if (code.dream.zchat.constants.Constants.GROUP_FILE_FOLDER.equals(folder)) {
            return groupFileMapper.countFileAccess(fileId, userId) > 0;
        }
        // 单条 SQL 判权，避免按 media/动态/联系人逐条查询的 N+1
        return momentsPostMapper.countAccessibleMomentsFile(fileId, userId) > 0;
    }

    // 朋友圈背景仅本人及未被对方设为仅聊天的好友可访问
    private boolean canAccessBackground(String name, String userId) {
        int dot = name.lastIndexOf('.');
        String ownerId = dot > 0 ? name.substring(0, dot) : name;
        if (ownerId.equals(userId)) {
            return true;
        }
        UserContact contact = userContactMapper.findByUserIdAndContactId(userId, ownerId);
        if (contact == null || !UserContactStatusEnum.FRIEND.getStatus().equals(contact.getStatus())) {
            return false;
        }
        UserContact reverse = userContactMapper.findByUserIdAndContactId(ownerId, userId);
        return reverse == null
                || !ContactPermissionEnum.ONLY_CHAT.getPermission().equals(reverse.getPermission());
    }
}
