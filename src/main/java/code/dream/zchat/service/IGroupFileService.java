package code.dream.zchat.service;

import code.dream.zchat.entity.req.groupfile.CreateGroupFolderReq;
import code.dream.zchat.entity.req.groupfile.CancelGroupFileUploadReq;
import code.dream.zchat.entity.req.groupfile.CompleteGroupFileUploadReq;
import code.dream.zchat.entity.req.groupfile.InitGroupFileUploadReq;
import code.dream.zchat.entity.req.groupfile.RenameGroupFileReq;
import code.dream.zchat.entity.req.groupfile.RenameGroupFolderReq;
import code.dream.zchat.entity.res.groupfile.GroupFileChunkRes;
import code.dream.zchat.entity.res.groupfile.GroupFileListRes;
import code.dream.zchat.entity.res.groupfile.GroupFileRes;
import code.dream.zchat.entity.res.groupfile.GroupFileUploadSessionRes;
import code.dream.zchat.entity.res.groupfile.GroupFolderRes;
import org.springframework.web.multipart.MultipartFile;

public interface IGroupFileService {
    GroupFileListRes list(String groupId, Long folderId, Integer page, Integer pageSize, String sort, String keyword);

    GroupFolderRes createFolder(CreateGroupFolderReq req);

    GroupFolderRes renameFolder(Long id, RenameGroupFolderReq req);

    void deleteFolder(Long id);

    GroupFileRes renameFile(Long id, RenameGroupFileReq req);

    void deleteFile(Long id);

    GroupFileRes getFileForDownload(Long id);

    GroupFileUploadSessionRes initUpload(InitGroupFileUploadReq req);

    GroupFileChunkRes uploadChunk(String uploadId, Integer chunkIndex, MultipartFile chunk);

    void cancelUpload(CancelGroupFileUploadReq req);

    GroupFileRes completeUpload(CompleteGroupFileUploadReq req);

    void cleanupExpiredUploads(long now);
}
