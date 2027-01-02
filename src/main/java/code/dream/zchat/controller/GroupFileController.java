package code.dream.zchat.controller;

import code.dream.zchat.config.AppConfigProperties;
import code.dream.zchat.constants.Constants;
import code.dream.zchat.entity.req.groupfile.CreateGroupFolderReq;
import code.dream.zchat.entity.req.groupfile.CancelGroupFileUploadReq;
import code.dream.zchat.entity.req.groupfile.CompleteGroupFileUploadReq;
import code.dream.zchat.entity.req.groupfile.InitGroupFileUploadReq;
import code.dream.zchat.entity.req.groupfile.RenameGroupFileReq;
import code.dream.zchat.entity.req.groupfile.RenameGroupFolderReq;
import code.dream.zchat.entity.res.common.Result;
import code.dream.zchat.entity.res.groupfile.GroupFileChunkRes;
import code.dream.zchat.entity.res.groupfile.GroupFileListRes;
import code.dream.zchat.entity.res.groupfile.GroupFileRes;
import code.dream.zchat.entity.res.groupfile.GroupFileUploadSessionRes;
import code.dream.zchat.entity.res.groupfile.GroupFolderRes;
import code.dream.zchat.exception.AppException;
import code.dream.zchat.interceptor.RateLimit;
import code.dream.zchat.service.IGroupFileService;
import code.dream.zchat.utils.FileTools;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.File;
import java.nio.charset.StandardCharsets;

@Tag(name = "群文件接口")
@RestController
@RequestMapping("/group/file")
@RequiredArgsConstructor
@Validated
public class GroupFileController {
    private final IGroupFileService groupFileService;
    private final AppConfigProperties appConfigProperties;

    @GetMapping("/list")
    @Operation(summary = "群文件列表")
    @RateLimit(action = "group:file:list", limit = 60)
    public Result<GroupFileListRes> list(
            @NotBlank @RequestParam("groupId") String groupId,
            @RequestParam(value = "folderId", required = false) Long folderId,
            @RequestParam(value = "page", defaultValue = "1") @Min(1) @Max(10000) Integer page,
            @RequestParam(value = "pageSize", defaultValue = "20") @Min(1) @Max(100) Integer pageSize,
            @RequestParam(value = "sort", defaultValue = "time_desc")
            @Pattern(regexp = "time_desc|name_asc|size_desc") String sort,
            @RequestParam(value = "keyword", required = false) String keyword) {
        return Result.success(groupFileService.list(groupId, folderId, page, pageSize, sort, keyword));
    }

    @PostMapping("/rename/{id}")
    @Operation(summary = "重命名群文件")
    @RateLimit(action = "group:file:rename", limit = 60)
    public Result<GroupFileRes> rename(@PathVariable("id") Long id,
                                       @Valid @RequestBody RenameGroupFileReq req) {
        return Result.success(groupFileService.renameFile(id, req));
    }

    @PostMapping("/delete/{id}")
    @Operation(summary = "删除群文件")
    @RateLimit(action = "group:file:delete", limit = 60)
    public Result<String> delete(@PathVariable("id") Long id) {
        groupFileService.deleteFile(id);
        return Result.success("success");
    }

    @GetMapping("/download/{id}")
    @Operation(summary = "下载群文件")
    @RateLimit(action = "group:file:download", limit = 60)
    public ResponseEntity<Resource> download(@PathVariable("id") Long id) {
        GroupFileRes res = groupFileService.getFileForDownload(id);
        String targetDir = appConfigProperties.getFileFolder() + "/" + Constants.GROUP_FILE_FOLDER;
        File file = new File(FileTools.targetPath(targetDir, res.getFileId(), res.getFileName()));
        if (!file.isFile()) {
            throw new AppException("文件不存在");
        }
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_OCTET_STREAM);
        headers.setContentDisposition(ContentDisposition.attachment()
                .filename(res.getFileName(), StandardCharsets.UTF_8).build());
        return ResponseEntity.ok().headers(headers).body(new FileSystemResource(file));
    }

    @PostMapping("/folder/create")
    @Operation(summary = "创建群文件夹")
    @RateLimit(action = "group:file:folder:create", limit = 20)
    public Result<GroupFolderRes> createFolder(@Valid @RequestBody CreateGroupFolderReq req) {
        return Result.success(groupFileService.createFolder(req));
    }

    @PostMapping("/folder/rename/{id}")
    @Operation(summary = "重命名群文件夹")
    @RateLimit(action = "group:file:folder:rename", limit = 60)
    public Result<GroupFolderRes> renameFolder(@PathVariable("id") Long id,
                                               @Valid @RequestBody RenameGroupFolderReq req) {
        return Result.success(groupFileService.renameFolder(id, req));
    }

    @PostMapping("/folder/delete/{id}")
    @Operation(summary = "删除群文件夹")
    @RateLimit(action = "group:file:folder:delete", limit = 60)
    public Result<String> deleteFolder(@PathVariable("id") Long id) {
        groupFileService.deleteFolder(id);
        return Result.success("success");
    }

    @PostMapping("/upload/init")
    @Operation(summary = "初始化群文件上传")
    @RateLimit(action = "group:file:upload:init", limit = 20)
    public Result<GroupFileUploadSessionRes> initUpload(@Valid @RequestBody InitGroupFileUploadReq req) {
        return Result.success(groupFileService.initUpload(req));
    }

    @PostMapping("/upload/chunk")
    @Operation(summary = "上传群文件分片")
    @RateLimit(action = "group:file:upload:chunk", limit = 300)
    public Result<GroupFileChunkRes> uploadChunk(
            @NotBlank @RequestParam("uploadId") String uploadId,
            @RequestParam("chunkIndex") @Min(0) Integer chunkIndex,
            @RequestParam("chunk") MultipartFile chunk) {
        return Result.success(groupFileService.uploadChunk(uploadId, chunkIndex, chunk));
    }

    @PostMapping("/upload/cancel")
    @Operation(summary = "取消群文件上传")
    @RateLimit(action = "group:file:upload:cancel", limit = 60)
    public Result<String> cancelUpload(@Valid @RequestBody CancelGroupFileUploadReq req) {
        groupFileService.cancelUpload(req);
        return Result.success("success");
    }

    @PostMapping("/upload/complete")
    @Operation(summary = "完成群文件上传")
    @RateLimit(action = "group:file:upload:complete", limit = 30)
    public Result<GroupFileRes> completeUpload(@Valid @RequestBody CompleteGroupFileUploadReq req) {
        return Result.success(groupFileService.completeUpload(req));
    }
}
