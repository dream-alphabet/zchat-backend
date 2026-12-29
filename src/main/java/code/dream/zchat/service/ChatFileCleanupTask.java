package code.dream.zchat.service;

import code.dream.zchat.config.AppConfigProperties;
import code.dream.zchat.controller.FileController;
import code.dream.zchat.mapper.ChatFileMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.io.File;
import java.util.List;
import java.util.regex.Pattern;

import static code.dream.zchat.constants.Constants.MESSAGE_FOLDER;
import static code.dream.zchat.constants.Constants.MOMENTS_FOLDER;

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

    private final ChatFileMapper chatFileMapper;
    private final AppConfigProperties appConfigProperties;

    @Scheduled(cron = "0 30 3 * * *")
    public void cleanupOrphans() {
        for (int batch = 0; batch < MAX_BATCHES; batch++) {
            List<Integer> ids = chatFileMapper.selectOrphanIds(BATCH_SIZE);
            if (ids == null || ids.isEmpty()) {
                return;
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
                deleteDiskFiles(id);
                FileController.evictFile(MESSAGE_FOLDER, id);
                FileController.evictFile(MOMENTS_FOLDER, id);
            }
            if (!progressed) {
                return;
            }
            if (ids.size() < BATCH_SIZE) {
                return;
            }
        }
    }

    private void deleteDiskFiles(Integer id) {
        Pattern pattern = Pattern.compile("^" + id + "(?:_cover)?\\.[A-Za-z0-9]+$");
        deleteMatching(new File(appConfigProperties.getFileFolder(), MESSAGE_FOLDER), pattern);
        deleteMatching(new File(appConfigProperties.getFileFolder(), MOMENTS_FOLDER), pattern);
    }

    private void deleteMatching(File dir, Pattern pattern) {
        File[] files = dir.listFiles();
        if (files == null) {
            return;
        }
        for (File file : files) {
            if (!file.isFile() || !pattern.matcher(file.getName()).matches()) {
                continue;
            }
            if (!file.delete()) {
                log.warn("孤儿文件删除失败, path: {}", file.getAbsolutePath());
            }
        }
    }
}
