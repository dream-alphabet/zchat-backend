package code.dream.zchat.service.impl;

import code.dream.zchat.config.AppConfigProperties;
import code.dream.zchat.constants.Constants;
import code.dream.zchat.entity.enums.GroupStatusEnum;
import code.dream.zchat.entity.enums.FileTypeEnum;
import code.dream.zchat.entity.enums.UserContactStatusEnum;
import code.dream.zchat.entity.enums.UserContactTypeEnum;
import code.dream.zchat.entity.po.ChatFile;
import code.dream.zchat.entity.po.Group;
import code.dream.zchat.entity.po.GroupFile;
import code.dream.zchat.entity.po.GroupFileFolder;
import code.dream.zchat.entity.po.GroupFileUpload;
import code.dream.zchat.entity.po.User;
import code.dream.zchat.entity.po.UserContact;
import code.dream.zchat.entity.req.groupfile.CreateGroupFolderReq;
import code.dream.zchat.entity.req.groupfile.CancelGroupFileUploadReq;
import code.dream.zchat.entity.req.groupfile.CompleteGroupFileUploadReq;
import code.dream.zchat.entity.req.groupfile.InitGroupFileUploadReq;
import code.dream.zchat.entity.req.groupfile.RenameGroupFileReq;
import code.dream.zchat.entity.req.groupfile.RenameGroupFolderReq;
import code.dream.zchat.entity.res.common.PageRes;
import code.dream.zchat.entity.res.groupfile.GroupFileChunkRes;
import code.dream.zchat.entity.res.groupfile.GroupFileListRes;
import code.dream.zchat.entity.res.groupfile.GroupFileRes;
import code.dream.zchat.entity.res.groupfile.GroupFileUploadSessionRes;
import code.dream.zchat.entity.res.groupfile.GroupFolderRes;
import code.dream.zchat.exception.AppException;
import code.dream.zchat.mapper.GroupFileFolderMapper;
import code.dream.zchat.mapper.GroupFileMapper;
import code.dream.zchat.mapper.GroupFileUploadMapper;
import code.dream.zchat.mapper.GroupMapper;
import code.dream.zchat.mapper.UserContactMapper;
import code.dream.zchat.service.ChatFileService;
import code.dream.zchat.service.IGroupFileService;
import code.dream.zchat.utils.FileTools;
import code.dream.zchat.utils.RedisUtils;
import code.dream.zchat.utils.StringTools;
import code.dream.zchat.utils.TransactionUtils;
import code.dream.zchat.utils.UserContextUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.FileSystemUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class GroupFileServiceImpl implements IGroupFileService {
    private static final Set<String> SORTS = Set.of("time_desc", "name_asc", "size_desc");
    private final GroupMapper groupMapper;
    private final UserContactMapper userContactMapper;
    private final GroupFileMapper groupFileMapper;
    private final GroupFileFolderMapper groupFileFolderMapper;
    @SuppressWarnings("unused")
    private final ChatFileService chatFileService;
    private final GroupFileUploadMapper groupFileUploadMapper;
    private final RedisUtils redisUtils;
    private final AppConfigProperties appConfigProperties;
    private final TransactionTemplate transactionTemplate;

    private record LockedFile(GroupFile file, Group group) {
    }

    private record LockedFolder(GroupFileFolder folder, Group group) {
    }

    @Override
    public GroupFileListRes list(String groupId, Long folderId, Integer page, Integer pageSize, String sort, String keyword) {
        String userId = currentUserId();
        requireLiveMember(groupId, userId, "群聊不存在或你不在该群");
        String kw = keyword == null ? "" : keyword.trim();
        if (kw.length() > 50) {
            throw new AppException("搜索关键词不能超过50个字符");
        }
        boolean searchAll = !kw.isEmpty();
        if (folderId != null) {
            GroupFileFolder folder = groupFileFolderMapper.selectById(folderId);
            if (folder == null || !groupId.equals(folder.getGroupId())) {
                throw new AppException("文件夹不存在");
            }
        }
        String safeSort = SORTS.contains(sort) ? sort : "time_desc";
        String mapperKeyword = searchAll ? escapeLike(kw) : null;
        long total = groupFileMapper.countFiles(groupId, folderId, searchAll, mapperKeyword);
        List<GroupFileRes> files = total == 0
                ? List.of()
                : groupFileMapper.selectFileList(groupId, folderId, searchAll, mapperKeyword,
                safeSort, (page - 1) * pageSize, pageSize);
        String ownerId = currentGroup(groupId).getGroupOwnerId();
        for (GroupFileRes file : files) {
            file.setCanManage(isOwner(ownerId, userId) || userId.equals(file.getUploaderId()));
        }
        List<GroupFolderRes> folders = searchAll || folderId != null
                ? List.of()
                : groupFileFolderMapper.selectByGroupId(groupId).stream()
                .map(f -> toFolderRes(f, isOwner(ownerId, userId) || userId.equals(f.getCreatorId())))
                .toList();
        long pages = total == 0 ? 0 : (total + pageSize - 1) / pageSize;
        PageRes<GroupFileRes> pageRes = new PageRes<>();
        pageRes.setTotal(total);
        pageRes.setPages(pages);
        pageRes.setHasMore(page < pages);
        pageRes.setList(files);
        GroupFileListRes res = new GroupFileListRes();
        res.setQuotaBytes(Constants.GROUP_FILE_QUOTA_BYTES);
        res.setUsedBytes(groupFileMapper.sumSizeByGroup(groupId));
        res.setFolders(folders);
        res.setFiles(pageRes);
        return res;
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public GroupFolderRes createFolder(CreateGroupFolderReq req) {
        String userId = currentUserId();
        Group group = lockLiveMember(req.getGroupId(), userId, "群聊不存在或你不在该群");
        long now = System.currentTimeMillis();
        GroupFileFolder folder = new GroupFileFolder();
        folder.setGroupId(req.getGroupId());
        folder.setFolderName(validateFolderName(req.getFolderName()));
        folder.setCreatorId(userId);
        folder.setCreatorName(displayName(userId, req.getGroupId()));
        folder.setCreateTime(now);
        folder.setUpdateTime(now);
        try {
            groupFileFolderMapper.insert(folder);
        } catch (DuplicateKeyException e) {
            throw new AppException("同名文件夹已存在");
        }
        return toFolderRes(folder, isOwner(group.getGroupOwnerId(), userId));
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public GroupFolderRes renameFolder(Long id, RenameGroupFolderReq req) {
        String userId = currentUserId();
        LockedFolder locked = lockLiveFolder(id, userId);
        if (!isOwner(locked.group().getGroupOwnerId(), userId)
                && !userId.equals(locked.folder().getCreatorId())) {
            throw new AppException("无权操作该文件夹");
        }
        GroupFileFolder folder = locked.folder();
        folder.setFolderName(validateFolderName(req.getFolderName()));
        folder.setUpdateTime(System.currentTimeMillis());
        try {
            groupFileFolderMapper.updateById(folder);
        } catch (DuplicateKeyException e) {
            throw new AppException("同名文件夹已存在");
        }
        return toFolderRes(folder, true);
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void deleteFolder(Long id) {
        String userId = currentUserId();
        LockedFolder locked = lockLiveFolder(id, userId);
        if (!isOwner(locked.group().getGroupOwnerId(), userId)
                && !userId.equals(locked.folder().getCreatorId())) {
            throw new AppException("无权操作该文件夹");
        }
        long count = groupFileMapper.countFiles(locked.folder().getGroupId(), id, false, null);
        if (count > 0) {
            throw new AppException("文件夹内还有文件，请先删除");
        }
        groupFileFolderMapper.deleteById(id);
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public GroupFileRes renameFile(Long id, RenameGroupFileReq req) {
        String userId = currentUserId();
        LockedFile locked = lockLiveFile(id, userId);
        if (!isOwner(locked.group().getGroupOwnerId(), userId)
                && !userId.equals(locked.file().getUploaderId())) {
            throw new AppException("无权操作该文件");
        }
        GroupFile file = locked.file();
        file.setFileName(validateRenameFileName(file.getFileName(), req.getFileName()));
        file.setUpdateTime(System.currentTimeMillis());
        groupFileMapper.updateById(file);
        return toFileRes(file, true);
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void deleteFile(Long id) {
        String userId = currentUserId();
        LockedFile locked = lockLiveFile(id, userId);
        if (!isOwner(locked.group().getGroupOwnerId(), userId)
                && !userId.equals(locked.file().getUploaderId())) {
            throw new AppException("无权操作该文件");
        }
        groupFileMapper.deleteById(id);
    }

    @Override
    public GroupFileRes getFileForDownload(Long id) {
        String userId = currentUserId();
        GroupFile file = groupFileMapper.selectById(id);
        if (file == null) {
            throw new AppException("文件不存在");
        }
        Group group = groupMapper.selectById(file.getGroupId());
        UserContact contact = userContactMapper.findByUserIdAndContactId(userId, file.getGroupId());
        if (!isLiveGroup(group) || !isMember(contact)) {
            throw new AppException("文件不存在");
        }
        return toFileRes(file, isOwner(group.getGroupOwnerId(), userId)
                || userId.equals(file.getUploaderId()));
    }

    @Override
    @Transactional
    public GroupFileUploadSessionRes initUpload(InitGroupFileUploadReq req) {
        String userId = currentUserId();
        lockLiveMember(req.getGroupId(), userId, "群聊不存在或你不在该群");
        if (req.getFileSize() == null || req.getFileSize() <= 0) {
            throw new AppException("文件不能为空");
        }
        if (StringTools.isEmpty(req.getFileName()) || req.getFileName().trim().isEmpty()) {
            throw new AppException("文件名不能为空");
        }
        if (req.getFolderId() != null) {
            GroupFileFolder folder = groupFileFolderMapper.selectById(req.getFolderId());
            if (folder == null || !req.getGroupId().equals(folder.getGroupId())) {
                throw new AppException("文件夹不存在");
            }
        }
        String fileName = FileTools.sanitizeFileName(req.getFileName(), 200);
        FileTypeEnum fileType = FileTypeEnum.getByExt(fileName);
        FileTools.validateFileSize(fileType, req.getFileSize());
        long now = System.currentTimeMillis();
        GroupFileUpload existing = groupFileUploadMapper.selectActiveForResume(userId, req.getGroupId(),
                req.getFolderId(), fileName, req.getFileSize(), req.getFingerprint(), now);
        if (existing != null) {
            return toUploadSessionRes(existing);
        }
        String uploadId = UUID.randomUUID().toString();
        int totalChunks = (int) ((req.getFileSize() + Constants.GROUP_FILE_CHUNK_BYTES - 1)
                / Constants.GROUP_FILE_CHUNK_BYTES);
        String quotaKey = Constants.UPLOAD_QUOTA_KEY_PREFIX + userId;
        String reservation = quotaKey + ":refund:" + uploadId;
        if (!redisUtils.tryAddQuota(quotaKey, reservation, req.getFileSize(),
                Constants.UPLOAD_QUOTA_BYTES_PER_MINUTE, Constants.UPLOAD_QUOTA_WINDOW_SECONDS)) {
            throw new AppException("上传内容过多，请稍后再试");
        }
        TransactionUtils.onRollback(() -> redisUtils.refundQuota(quotaKey, reservation, req.getFileSize()));
        GroupFileUpload session = new GroupFileUpload();
        session.setUploadId(uploadId);
        session.setGroupId(req.getGroupId());
        session.setFolderId(req.getFolderId());
        session.setUserId(userId);
        session.setFileName(fileName);
        session.setFileSize(req.getFileSize());
        session.setFileType(fileType.getType());
        session.setChunkSize(Constants.GROUP_FILE_CHUNK_BYTES);
        session.setTotalChunks(totalChunks);
        session.setUploadedChunks(0);
        session.setFingerprint(req.getFingerprint());
        session.setStatus(0);
        session.setCreateTime(now);
        session.setUpdateTime(now);
        session.setExpireTime(now + Constants.GROUP_FILE_UPLOAD_EXPIRE_MS);
        try {
            groupFileUploadMapper.insert(session);
        } catch (RuntimeException e) {
            redisUtils.refundQuota(quotaKey, reservation, req.getFileSize());
            throw e;
        }
        return toUploadSessionRes(session);
    }

    @Override
    @Transactional
    public GroupFileChunkRes uploadChunk(String uploadId, Integer chunkIndex, MultipartFile chunk) {
        String userId = currentUserId();
        GroupFileUpload session = groupFileUploadMapper.selectById(uploadId);
        if (session == null || !userId.equals(session.getUserId())) {
            throw new AppException("上传会话不存在或已过期");
        }
        // 与解散群串行：先锁群行，再在群行锁内重新锁定上传会话
        lockLiveMember(session.getGroupId(), userId, "群聊不存在或你不在该群");
        session = groupFileUploadMapper.selectByUploadIdForUpdate(uploadId);
        long now = System.currentTimeMillis();
        if (!isActiveSession(session, userId, now)) {
            throw new AppException("上传会话不存在或已过期");
        }
        if (chunkIndex == null || chunkIndex < 0 || chunkIndex >= session.getTotalChunks()) {
            throw new AppException("分片索引不正确");
        }
        if (chunkIndex < session.getUploadedChunks()) {
            return toChunkRes(session);
        }
        if (chunkIndex > session.getUploadedChunks()) {
            throw new AppException("分片顺序错误，请重新获取上传进度");
        }
        int expected = expectedChunkSize(session, chunkIndex);
        writeChunk(uploadId, chunkIndex, expected, chunk);
        session.setUploadedChunks(chunkIndex + 1);
        session.setUpdateTime(now);
        session.setExpireTime(now + Constants.GROUP_FILE_UPLOAD_EXPIRE_MS);
        groupFileUploadMapper.updateById(session);
        return toChunkRes(session);
    }

    @Override
    @Transactional
    public void cancelUpload(CancelGroupFileUploadReq req) {
        String userId = currentUserId();
        GroupFileUpload session = groupFileUploadMapper.selectByUploadIdForUpdate(req.getUploadId());
        long now = System.currentTimeMillis();
        if (session == null || !userId.equals(session.getUserId())) {
            return;
        }
        if (!isActiveSession(session, userId, now)) {
            return;
        }
        String uploadId = session.getUploadId();
        String quotaKey = Constants.UPLOAD_QUOTA_KEY_PREFIX + userId;
        String reservation = quotaKey + ":refund:" + uploadId;
        groupFileUploadMapper.deleteById(uploadId);
        TransactionUtils.afterCommit(() -> {
            redisUtils.refundQuota(quotaKey, reservation, session.getFileSize());
            deleteUploadTempDir(uploadId);
        });
    }

    @Override
    public GroupFileRes completeUpload(CompleteGroupFileUploadReq req) {
        String userId = currentUserId();
        GroupFileUpload session = groupFileUploadMapper.selectById(req.getUploadId());
        if (session == null || !userId.equals(session.getUserId())) {
            throw new AppException("上传会话不存在或已过期");
        }
        Group group = groupMapper.selectById(session.getGroupId());
        UserContact contact = userContactMapper.findByUserIdAndContactId(userId, session.getGroupId());
        if (!isLiveGroup(group) || !isMember(contact)) {
            throw new AppException("群聊不存在或你不在该群");
        }
        if (Integer.valueOf(1).equals(session.getStatus())) {
            return requireExistingFile(session, group, userId);
        }
        long now = System.currentTimeMillis();
        if (!Integer.valueOf(0).equals(session.getStatus()) || session.getExpireTime() == null
                || session.getExpireTime() <= now) {
            throw new AppException("上传会话不存在或已过期");
        }
        if (session.getUploadedChunks() == null || session.getTotalChunks() == null
                || session.getUploadedChunks() < session.getTotalChunks()) {
            throw new AppException("上传尚未完成");
        }
        if (session.getFolderId() != null) {
            GroupFileFolder folder = groupFileFolderMapper.selectById(session.getFolderId());
            if (folder == null || !session.getGroupId().equals(folder.getGroupId())) {
                throw new AppException("文件夹不存在");
            }
        }
        File targetDir = new File(appConfigProperties.getFileFolder(), Constants.GROUP_FILE_FOLDER);
        ensureDirectory(targetDir);
        File merged = new File(targetDir, ".upload_" + UUID.randomUUID() + ".tmp");
        mergeChunks(session, merged);
        ChatFileService.PreparedFile prepared;
        try {
            FileTypeEnum fileType = FileTypeEnum.fromType(session.getFileType());
            if (fileType == FileTypeEnum.IMAGE) {
                FileTools.validateImageDimensions(merged);
            }
            prepared = chatFileService.prepare(merged, session.getFileName(),
                    fileType, Constants.GROUP_FILE_FOLDER);
        } catch (RuntimeException e) {
            merged.delete();
            throw e;
        }
        boolean committed = false;
        try {
            GroupFileRes res = transactionTemplate.execute(status -> {
                Group lockedGroup = groupMapper.selectByIdForUpdate(session.getGroupId());
                UserContact lockedContact = userContactMapper.findByUserIdAndContactId(userId, session.getGroupId());
                if (!isLiveGroup(lockedGroup) || !isMember(lockedContact)) {
                    throw new AppException("群聊不存在或你不在该群");
                }
                if (session.getFolderId() != null) {
                    GroupFileFolder folder = groupFileFolderMapper.selectById(session.getFolderId());
                    if (folder == null || !session.getGroupId().equals(folder.getGroupId())) {
                        throw new AppException("文件夹不存在");
                    }
                }
                GroupFileUpload locked = groupFileUploadMapper.selectByUploadIdForUpdate(session.getUploadId());
                long txNow = System.currentTimeMillis();
                if (locked == null || !userId.equals(locked.getUserId())) {
                    throw new AppException("上传会话不存在或已过期");
                }
                if (Integer.valueOf(1).equals(locked.getStatus())) {
                    return requireExistingFile(locked, lockedGroup, userId);
                }
                if (!Integer.valueOf(0).equals(locked.getStatus()) || locked.getExpireTime() == null
                        || locked.getExpireTime() <= txNow) {
                    throw new AppException("上传会话不存在或已过期");
                }
                if (locked.getUploadedChunks() == null || locked.getTotalChunks() == null
                        || !locked.getUploadedChunks().equals(locked.getTotalChunks())) {
                    throw new AppException("上传尚未完成");
                }
                if (!Objects.equals(locked.getFileSize(), session.getFileSize())
                        || !Objects.equals(locked.getFileName(), session.getFileName())
                        || !Objects.equals(locked.getFolderId(), session.getFolderId())
                        || !Objects.equals(locked.getFileType(), session.getFileType())) {
                    throw new AppException("上传会话不存在或已过期");
                }
                long used = groupFileMapper.sumSizeByGroup(session.getGroupId());
                if (used + locked.getFileSize() > Constants.GROUP_FILE_QUOTA_BYTES) {
                    throw new AppException("群文件空间不足，请清理后再上传");
                }
                ChatFile chatFile = chatFileService.savePrepared(prepared);
                GroupFile file = new GroupFile();
                file.setGroupId(session.getGroupId());
                file.setFolderId(locked.getFolderId());
                file.setFileId(chatFile.getId());
                file.setFileName(locked.getFileName());
                file.setFileSize(locked.getFileSize());
                file.setFileType(locked.getFileType());
                file.setUploaderId(userId);
                file.setUploaderName(displayNameOf(lockedContact));
                file.setCreateTime(txNow);
                file.setUpdateTime(txNow);
                groupFileMapper.insert(file);
                locked.setStatus(1);
                locked.setResultFileId(file.getId());
                locked.setUpdateTime(txNow);
                groupFileUploadMapper.updateById(locked);
                return toFileRes(file, isOwner(lockedGroup.getGroupOwnerId(), userId));
            });
            committed = true;
            return res;
        } finally {
            chatFileService.discard(prepared);
            if (committed) {
                deleteUploadTempDir(session.getUploadId());
            }
        }
    }

    private GroupFileRes requireExistingFile(GroupFileUpload session, Group group, String userId) {
        GroupFile file = session.getResultFileId() == null
                ? null : groupFileMapper.selectById(session.getResultFileId());
        if (file == null || !session.getGroupId().equals(file.getGroupId())) {
            throw new AppException("文件不存在");
        }
        return toFileRes(file, isOwner(group.getGroupOwnerId(), userId)
                || userId.equals(file.getUploaderId()));
    }

    @Override
    @Transactional
    public void cleanupExpiredUploads(long now) {
        for (int batch = 0; batch < 100; batch++) {
            List<String> ids = groupFileUploadMapper.selectExpiredUploadIds(now, 100);
            if (ids == null || ids.isEmpty()) {
                return;
            }
            boolean progressed = false;
            for (String id : ids) {
                GroupFileUpload row = groupFileUploadMapper.selectByUploadIdForUpdate(id);
                if (row == null || row.getExpireTime() == null || row.getExpireTime() >= now) {
                    continue;
                }
                if (groupFileUploadMapper.deleteById(id) == 0) {
                    continue;
                }
                progressed = true;
                if (Integer.valueOf(0).equals(row.getStatus())) {
                    String quotaKey = Constants.UPLOAD_QUOTA_KEY_PREFIX + row.getUserId();
                    String reservation = quotaKey + ":refund:" + id;
                    TransactionUtils.afterCommit(() -> {
                        redisUtils.refundQuota(quotaKey, reservation, row.getFileSize());
                        deleteUploadTempDir(id);
                    });
                }
            }
            if (!progressed || ids.size() < 100) {
                return;
            }
        }
    }

    private void ensureDirectory(File dir) {
        if (!dir.exists() && !dir.mkdirs()) {
            throw new AppException("文件保存失败");
        }
    }

    private void mergeChunks(GroupFileUpload session, File merged) {
        File shardDir = new File(uploadTempRoot(), session.getUploadId());
        byte[] buffer = new byte[8192];
        long total = 0;
        try (OutputStream out = new FileOutputStream(merged)) {
            for (int i = 0; i < session.getTotalChunks(); i++) {
                File shard = new File(shardDir, i + ".part");
                if (!shard.isFile() || shard.length() != expectedChunkSize(session, i)) {
                    throw new AppException("上传尚未完成");
                }
                try (InputStream in = new FileInputStream(shard)) {
                    int len;
                    while ((len = in.read(buffer)) != -1) {
                        out.write(buffer, 0, len);
                        total += len;
                    }
                }
            }
            if (total != session.getFileSize()) {
                throw new AppException("上传尚未完成");
            }
        } catch (AppException e) {
            merged.delete();
            throw e;
        } catch (IOException e) {
            merged.delete();
            throw new AppException("文件保存失败");
        }
    }

    private boolean isActiveSession(GroupFileUpload session, String userId, long now) {
        return session != null
                && userId.equals(session.getUserId())
                && Integer.valueOf(0).equals(session.getStatus())
                && session.getExpireTime() != null
                && session.getExpireTime() > now;
    }

    private int expectedChunkSize(GroupFileUpload session, int chunkIndex) {
        if (chunkIndex == session.getTotalChunks() - 1) {
            return (int) (session.getFileSize()
                    - (long) (session.getTotalChunks() - 1) * session.getChunkSize());
        }
        return session.getChunkSize();
    }

    private void writeChunk(String uploadId, int chunkIndex, int expected, MultipartFile chunk) {
        File dir = new File(uploadTempRoot(), uploadId);
        if (!dir.exists() && !dir.mkdirs()) {
            throw new AppException("文件保存失败");
        }
        File tmp = new File(dir, chunkIndex + ".part.tmp");
        try (InputStream in = chunk.getInputStream(); OutputStream out = new FileOutputStream(tmp)) {
            byte[] buffer = new byte[8192];
            long total = 0;
            int len;
            while ((len = in.read(buffer)) != -1) {
                total += len;
                if (total > expected) {
                    throw new AppException("分片大小不正确");
                }
                out.write(buffer, 0, len);
            }
            if (total != expected) {
                throw new AppException("分片大小不正确");
            }
        } catch (AppException e) {
            tmp.delete();
            throw e;
        } catch (IOException e) {
            tmp.delete();
            throw new AppException("文件保存失败");
        }
        try {
            Files.move(tmp.toPath(), new File(dir, chunkIndex + ".part").toPath(),
                    StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            tmp.delete();
            throw new AppException("文件保存失败");
        }
    }

    private String uploadTempRoot() {
        return appConfigProperties.getFileFolder() + "/" + Constants.GROUP_UPLOAD_TEMP_FOLDER;
    }

    private void deleteUploadTempDir(String uploadId) {
        File dir = new File(uploadTempRoot(), uploadId);
        if (!dir.exists()) {
            return;
        }
        if (!FileSystemUtils.deleteRecursively(dir)) {
            log.warn("群文件分片目录清理失败, uploadId: {}", uploadId);
        }
    }

    private GroupFileUploadSessionRes toUploadSessionRes(GroupFileUpload session) {
        GroupFileUploadSessionRes res = new GroupFileUploadSessionRes();
        res.setUploadId(session.getUploadId());
        res.setChunkSize(session.getChunkSize());
        res.setTotalChunks(session.getTotalChunks());
        res.setUploadedChunks(session.getUploadedChunks());
        res.setExpireTime(session.getExpireTime());
        return res;
    }

    private GroupFileChunkRes toChunkRes(GroupFileUpload session) {
        GroupFileChunkRes res = new GroupFileChunkRes();
        res.setUploadedChunks(session.getUploadedChunks());
        res.setTotalChunks(session.getTotalChunks());
        return res;
    }

    private String currentUserId() {
        User user = UserContextUtils.getUser();
        if (user == null || StringTools.isEmpty(user.getUserId())) {
            throw new AppException("请先登录");
        }
        return user.getUserId();
    }

    private Group requireLiveMember(String groupId, String userId, String message) {
        Group group = currentGroup(groupId);
        UserContact contact = userContactMapper.findByUserIdAndContactId(userId, groupId);
        if (!isLiveGroup(group) || !isMember(contact)) {
            throw new AppException(message);
        }
        return group;
    }

    private Group lockLiveMember(String groupId, String userId, String message) {
        Group group = groupMapper.selectByIdForUpdate(groupId);
        UserContact contact = userContactMapper.findByUserIdAndContactId(userId, groupId);
        if (!isLiveGroup(group) || !isMember(contact)) {
            throw new AppException(message);
        }
        return group;
    }

    private Group currentGroup(String groupId) {
        Group group = groupMapper.selectById(groupId);
        if (!isLiveGroup(group)) {
            throw new AppException("群聊不存在或你不在该群");
        }
        return group;
    }

    private boolean isLiveGroup(Group group) {
        return group != null && GroupStatusEnum.NORMAL.getStatus().equals(group.getStatus());
    }

    private boolean isMember(UserContact contact) {
        return contact != null
                && UserContactStatusEnum.FRIEND.getStatus().equals(contact.getStatus())
                && UserContactTypeEnum.GROUP.getType().equals(contact.getContactType());
    }

    private boolean isOwner(String ownerId, String userId) {
        return userId.equals(ownerId);
    }

    private LockedFile lockLiveFile(Long id, String userId) {
        GroupFile file = groupFileMapper.selectById(id);
        if (file == null) {
            throw new AppException("文件不存在");
        }
        Group group = groupMapper.selectByIdForUpdate(file.getGroupId());
        UserContact contact = userContactMapper.findByUserIdAndContactId(userId, file.getGroupId());
        if (!isLiveGroup(group) || !isMember(contact)) {
            throw new AppException("文件不存在");
        }
        GroupFile fresh = groupFileMapper.selectById(id);
        if (fresh == null) {
            throw new AppException("文件不存在");
        }
        return new LockedFile(fresh, group);
    }

    private LockedFolder lockLiveFolder(Long id, String userId) {
        GroupFileFolder folder = groupFileFolderMapper.selectById(id);
        if (folder == null) {
            throw new AppException("文件夹不存在");
        }
        Group group = groupMapper.selectByIdForUpdate(folder.getGroupId());
        UserContact contact = userContactMapper.findByUserIdAndContactId(userId, folder.getGroupId());
        if (!isLiveGroup(group) || !isMember(contact)) {
            throw new AppException("文件夹不存在");
        }
        GroupFileFolder fresh = groupFileFolderMapper.selectById(id);
        if (fresh == null) {
            throw new AppException("文件夹不存在");
        }
        return new LockedFolder(fresh, group);
    }

    private String validateFolderName(String raw) {
        String name = raw == null ? "" : raw.trim();
        if (name.isEmpty()) {
            throw new AppException("文件夹名称不能为空");
        }
        if (name.length() > 50) {
            throw new AppException("文件夹名称不能超过50个字符");
        }
        if (name.contains("/") || name.contains("\\") || hasControl(name)) {
            throw new AppException("文件夹名称不能包含特殊字符");
        }
        return name;
    }

    private String validateRenameFileName(String oldName, String raw) {
        String name = raw == null ? "" : raw.trim();
        if (name.isEmpty()) {
            throw new AppException("文件名不能为空");
        }
        if (name.equals(".") || name.equals("..")) {
            throw new AppException("文件名不能包含特殊字符");
        }
        if (name.length() > 200) {
            throw new AppException("文件名过长");
        }
        if (name.contains("/") || name.contains("\\") || hasControl(name)) {
            throw new AppException("文件名不能包含特殊字符");
        }
        if (!extensionOf(oldName).equals(extensionOf(name))) {
            throw new AppException("不能修改文件扩展名");
        }
        return name;
    }

    private String extensionOf(String name) {
        int dot = name.lastIndexOf('.');
        if (dot <= 0 || dot == name.length() - 1) {
            return "";
        }
        return name.substring(dot + 1);
    }

    private boolean hasControl(String value) {
        return value.chars().anyMatch(Character::isISOControl);
    }

    private String escapeLike(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private String displayName(String userId, String groupId) {
        return displayNameOf(userContactMapper.findByUserIdAndContactId(userId, groupId));
    }

    private String displayNameOf(UserContact contact) {
        if (contact != null && !StringTools.isEmpty(contact.getGroupNickname())) {
            return contact.getGroupNickname();
        }
        User user = UserContextUtils.getUser();
        return user == null || user.getNickname() == null ? "" : user.getNickname();
    }

    private GroupFileRes toFileRes(GroupFile file, boolean canManage) {
        GroupFileRes res = new GroupFileRes();
        res.setId(file.getId());
        res.setFolderId(file.getFolderId());
        res.setFileId(file.getFileId());
        res.setFileName(file.getFileName());
        res.setFileSize(file.getFileSize());
        res.setFileType(file.getFileType());
        res.setUploaderId(file.getUploaderId());
        res.setUploaderName(file.getUploaderName());
        res.setCreateTime(file.getCreateTime());
        res.setUpdateTime(file.getUpdateTime());
        res.setCanManage(canManage);
        return res;
    }

    private GroupFolderRes toFolderRes(GroupFileFolder folder, boolean canManage) {
        GroupFolderRes res = new GroupFolderRes();
        res.setId(folder.getId());
        res.setFolderName(folder.getFolderName());
        res.setCreatorId(folder.getCreatorId());
        res.setCreatorName(folder.getCreatorName());
        res.setCreateTime(folder.getCreateTime());
        res.setUpdateTime(folder.getUpdateTime());
        res.setCanManage(canManage);
        return res;
    }
}
