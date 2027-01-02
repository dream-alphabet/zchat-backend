package code.dream.zchat.service;

import code.dream.zchat.config.AppConfigProperties;
import code.dream.zchat.controller.FileController;
import code.dream.zchat.mapper.ChatFileMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static code.dream.zchat.constants.Constants.MESSAGE_FOLDER;
import static code.dream.zchat.constants.Constants.MOMENTS_FOLDER;
import static code.dream.zchat.constants.Constants.AVATAR_FOLDER;
import static code.dream.zchat.constants.Constants.MOMENTS_BACKGROUND_FOLDER;
import static code.dream.zchat.constants.Constants.GROUP_FILE_FOLDER;
import static code.dream.zchat.constants.Constants.GROUP_UPLOAD_TEMP_FOLDER;

/**
 * 定期清理没有任何消息/快照/朋友圈引用的 chat_file 记录及本地磁盘文件
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ChatFileCleanupTask {
    private static final int BATCH_SIZE = 500;
    // 单次最多处理 100 批，避免极端情况下长时间占用数据库
    private static final int MAX_BATCHES = 100;
    // 文件名匹配模式：{id}.{ext} 或 {id}_cover.jpg
    private static final Pattern FILE_NAME_PATTERN = Pattern.compile("^(\\d+)(?:_cover)?(?:\\.[A-Za-z0-9]+)?$");
    // 上传/封面/头像生成的临时文件：.upload_<uuid>.tmp、.<id>_cover_<uuid>.tmp.jpg 或 .<contactId>_<uuid>.tmp
    private static final Pattern TEMP_FILE_PATTERN = Pattern.compile("^\\.(?:upload_|[A-Za-z0-9]+_).+\\.tmp(?:\\.jpg)?$");
    // 临时文件超过 1 天仍存在视为进程异常退出的残留
    private static final long TEMP_FILE_MAX_AGE_MS = 24 * 60 * 60 * 1000L;

    private final ChatFileMapper chatFileMapper;
    private final AppConfigProperties appConfigProperties;
    private final IGroupFileService groupFileService;

    @Scheduled(cron = "0 30 3 * * *")
    public void cleanupOrphans() {
        Map<Integer, List<File>> messages = null;
        Map<Integer, List<File>> moments = null;
        Map<Integer, List<File>> groupFiles = null;
        boolean indexesBuilt = false;
        for (int batch = 0; batch < MAX_BATCHES; batch++) {
            List<Integer> ids = chatFileMapper.selectOrphanIds(BATCH_SIZE);
            if (ids == null || ids.isEmpty()) {
                return;
            }
            if (!indexesBuilt) {
                // 有孤儿时才列目录建索引，整个清理过程只列一次，批次间复用同一份 id -> 文件索引
                messages = indexDir(new File(appConfigProperties.getFileFolder(), MESSAGE_FOLDER));
                moments = indexDir(new File(appConfigProperties.getFileFolder(), MOMENTS_FOLDER));
                groupFiles = indexDir(new File(appConfigProperties.getFileFolder(), GROUP_FILE_FOLDER));
                indexesBuilt = true;
            }
            boolean progressed = false;
            for (Integer id : ids) {
                if (id == null) {
                    continue;
                }
                if (chatFileMapper.deleteOrphanById(id) == 0) {
                    continue;
                }
                progressed = true;
                deleteIndexed(messages, id);
                deleteIndexed(moments, id);
                deleteIndexed(groupFiles, id);
                FileController.evictFile(id);
            }
            if (!progressed) {
                return;
            }
            if (ids.size() < BATCH_SIZE) {
                return;
            }
        }
    }

    // 单独清理进程异常退出残留的上传/封面临时文件（正式文件索引不匹配这些名字）
    @Scheduled(cron = "0 45 3 * * *")
    public void cleanupStaleTempFiles() {
        long now = System.currentTimeMillis();
        long cutoff = now - TEMP_FILE_MAX_AGE_MS;
        groupFileService.cleanupExpiredUploads(now);
        cleanupTempDir(new File(appConfigProperties.getFileFolder(), AVATAR_FOLDER), cutoff);
        cleanupTempDir(new File(appConfigProperties.getFileFolder(), MESSAGE_FOLDER), cutoff);
        cleanupTempDir(new File(appConfigProperties.getFileFolder(), MOMENTS_FOLDER), cutoff);
        cleanupTempDir(new File(appConfigProperties.getFileFolder(), MOMENTS_BACKGROUND_FOLDER), cutoff);
        cleanupTempDir(new File(appConfigProperties.getFileFolder(), GROUP_FILE_FOLDER), cutoff);
        cleanupGroupUploadTempDirs(new File(appConfigProperties.getFileFolder(), GROUP_UPLOAD_TEMP_FOLDER),
                cutoff);
    }

    private void cleanupTempDir(File dir, long cutoff) {
        File[] files = dir.listFiles();
        if (files == null) {
            return;
        }
        for (File file : files) {
            if (!file.isFile() || !TEMP_FILE_PATTERN.matcher(file.getName()).matches()) {
                continue;
            }
            if (file.lastModified() >= cutoff) {
                continue;
            }
            if (!file.delete()) {
                log.warn("临时文件删除失败, path: {}", file.getAbsolutePath());
            }
        }
    }

    private void cleanupGroupUploadTempDirs(File dir, long cutoff) {
        File[] dirs = dir.listFiles();
        if (dirs == null) {
            return;
        }
        for (File sub : dirs) {
            if (!sub.isDirectory() || sub.lastModified() >= cutoff) {
                continue;
            }
            if (!deleteRecursively(sub)) {
                log.warn("群文件分片目录清理失败, path: {}", sub.getAbsolutePath());
            }
        }
    }

    private boolean deleteRecursively(File file) {
        if (!file.exists()) {
            return true;
        }
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) {
                if (!deleteRecursively(child)) {
                    return false;
                }
            }
        }
        return file.delete();
    }

    // 把目录下的文件名按文件 id 建索引（{id}.ext 与 {id}_cover.jpg 归到同一个 id）
    private Map<Integer, List<File>> indexDir(File dir) {
        Map<Integer, List<File>> index = new HashMap<>();
        File[] files = dir.listFiles();
        if (files == null) {
            return index;
        }
        for (File file : files) {
            if (!file.isFile()) {
                continue;
            }
            Matcher matcher = FILE_NAME_PATTERN.matcher(file.getName());
            if (!matcher.matches()) {
                continue;
            }
            Integer id;
            try {
                id = Integer.parseInt(matcher.group(1));
            } catch (NumberFormatException e) {
                continue;
            }
            index.computeIfAbsent(id, k -> new ArrayList<>()).add(file);
        }
        return index;
    }

    private void deleteIndexed(Map<Integer, List<File>> index, Integer id) {
        List<File> files = index.remove(id);
        if (files == null) {
            log.debug("孤儿文件已不在磁盘上, id: {}", id);
            return;
        }
        for (File file : files) {
            if (!file.delete()) {
                log.warn("孤儿文件删除失败, path: {}", file.getAbsolutePath());
            }
        }
    }
}
