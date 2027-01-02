package code.dream.zchat.service;

import code.dream.zchat.config.AppConfigProperties;
import code.dream.zchat.entity.enums.FileTypeEnum;
import code.dream.zchat.entity.po.ChatFile;
import code.dream.zchat.exception.AppException;
import code.dream.zchat.mapper.ChatFileMapper;
import code.dream.zchat.utils.FileTools;
import code.dream.zchat.utils.TransactionUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.File;

/**
 * 文件记录与磁盘写入：按哈希去重，事务提交前写盘、回滚时删除，避免提交后写盘失败
 */
@Service
@RequiredArgsConstructor
public class ChatFileService {
    private final ChatFileMapper chatFileMapper;
    private final AppConfigProperties appConfigProperties;

    /**
     * 已落临时文件并算好哈希的上传文件，供在数据库事务外预处理大文件
     */
    public record PreparedFile(String tempPath, String hash, String targetDir, String originalFilename,
                               long fileSize, FileTypeEnum fileType) {
    }

    /**
     * 在事务外把上传内容写入临时文件并计算哈希，避免持有数据库连接期间做磁盘 IO
     */
    public PreparedFile prepare(MultipartFile file, FileTypeEnum fileType, String folder) {
        String targetDir = appConfigProperties.getFileFolder() + "/" + folder;
        FileTools.TempFile temp = FileTools.saveTempFile(file, targetDir);
        // 落盘和消息里使用同一份清洗后的文件名，客户端按后缀拼接的 URL 才能命中磁盘文件
        String filename = FileTools.sanitizeFileName(file.getOriginalFilename(), 200);
        return new PreparedFile(temp.path(), temp.hash(), targetDir, filename, file.getSize(), fileType);
    }

    /**
     * 分片合并后的已落盘临时文件：流式计算哈希后复用去重保存流程
     */
    public PreparedFile prepare(File tempFile, String originalFilename, FileTypeEnum fileType, String folder) {
        String targetDir = appConfigProperties.getFileFolder() + "/" + folder;
        String hash = FileTools.hashFile(tempFile.getPath());
        String filename = FileTools.sanitizeFileName(originalFilename, 200);
        return new PreparedFile(tempFile.getPath(), hash, targetDir, filename, tempFile.length(), fileType);
    }

    /**
     * 清理未被 savePrepared 消费的临时文件（已写入数据库逻辑后临时文件会被改名，不存在则忽略）
     */
    public void discard(PreparedFile prepared) {
        if (prepared == null || prepared.tempPath() == null) {
            return;
        }
        File tmp = new File(prepared.tempPath());
        if (tmp.exists()) {
            tmp.delete();
        }
    }

    /**
     * 把已预处理的文件写入数据库并落成正式文件
     */
    public ChatFile savePrepared(PreparedFile prepared) {
        String fileHash = prepared.hash();
        long fileSize = prepared.fileSize();
        String targetDir = prepared.targetDir();
        String originalFilename = prepared.originalFilename();
        FileTypeEnum fileType = prepared.fileType();
        String tempPath = prepared.tempPath();
        boolean moved = false;
        try {
            // 用锁定读复用记录：锁住到事务提交，避免孤儿清理任务在引用写入前删掉该记录和磁盘文件
            ChatFile existing = chatFileMapper.getByHashAndSizeForUpdate(fileHash, fileSize);
            if (existing != null) {
                moved = ensureExistingFile(existing, tempPath, targetDir, originalFilename, fileType);
                return existing;
            }
            ChatFile newFile = new ChatFile();
            newFile.setFileHash(fileHash);
            newFile.setFileSize(fileSize);
            newFile.setFileType(fileType.getType());
            try {
                chatFileMapper.insert(newFile);
            } catch (org.springframework.dao.DuplicateKeyException e) {
                // 并发上传相同文件：用锁定读拿到已存在记录（RR 下普通快照读看不到新提交的行）
                ChatFile locked = chatFileMapper.getByHashAndSizeForUpdate(fileHash, fileSize);
                if (locked == null) {
                    throw new AppException("文件保存失败");
                }
                moved = ensureExistingFile(locked, tempPath, targetDir, originalFilename, fileType);
                return locked;
            }
            String savePath = FileTools.moveTempFile(tempPath, newFile.getId(), targetDir, originalFilename);
            moved = true;
            TransactionUtils.onRollback(() -> {
                File saved = new File(savePath);
                if (saved.exists() && !saved.delete()) {
                    // 清理失败只影响磁盘占用，不回滚业务
                }
            });
            if (fileType == FileTypeEnum.VIDEO) {
                // 提交成功后再生成封面，避免回滚事务仍跑 ffmpeg
                Integer savedId = newFile.getId();
                TransactionUtils.afterCommit(() -> FileTools.generateCoverAsync(savePath, savedId, targetDir));
            }
            return newFile;
        } finally {
            if (!moved) {
                File tmp = new File(tempPath);
                if (tmp.exists()) {
                    tmp.delete();
                }
            }
        }
    }

    /**
     * 复用已有 chat_file 记录时，确保当前请求扩展名对应的文件也存在（例如 a.jpg 与 a.jpeg 同字节），
     * 缺失时把临时文件落成别名；视频缺封面时补生成。
     */
    private boolean ensureExistingFile(ChatFile existing, String tempPath, String targetDir,
                                       String originalFilename, FileTypeEnum fileType) {
        String targetPath = FileTools.targetPath(targetDir, existing.getId(), originalFilename);
        boolean moved = false;
        if (!new File(targetPath).exists()) {
            FileTools.moveTempFile(tempPath, existing.getId(), targetDir, originalFilename);
            moved = true;
            // shortcut: 回滚不删除别名文件（并发事务可能已提交并引用同一路径），失败重试可能留下无主别名，将来有文件引用表后再精确清理
        }
        if (fileType == FileTypeEnum.VIDEO) {
            String coverPath = targetDir + "/" + existing.getId() + "_cover.jpg";
            if (!new File(coverPath).exists()) {
                Integer fileId = existing.getId();
                TransactionUtils.afterCommit(() -> FileTools.generateCoverAsync(targetPath, fileId, targetDir));
            }
        }
        return moved;
    }
}
