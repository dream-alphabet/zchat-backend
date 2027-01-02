package code.dream.zchat.service;

import code.dream.zchat.config.AppConfigProperties;
import code.dream.zchat.entity.enums.FileTypeEnum;
import code.dream.zchat.entity.enums.GroupStatusEnum;
import code.dream.zchat.entity.enums.UserContactStatusEnum;
import code.dream.zchat.entity.po.ChatFile;
import code.dream.zchat.entity.po.Group;
import code.dream.zchat.entity.po.GroupFile;
import code.dream.zchat.entity.po.GroupFileFolder;
import code.dream.zchat.entity.po.GroupFileUpload;
import code.dream.zchat.entity.po.User;
import code.dream.zchat.entity.po.UserContact;
import code.dream.zchat.entity.req.groupfile.CreateGroupFolderReq;
import code.dream.zchat.entity.req.groupfile.CompleteGroupFileUploadReq;
import code.dream.zchat.entity.req.groupfile.CancelGroupFileUploadReq;
import code.dream.zchat.entity.req.groupfile.InitGroupFileUploadReq;
import code.dream.zchat.entity.req.groupfile.RenameGroupFileReq;
import code.dream.zchat.entity.req.groupfile.RenameGroupFolderReq;
import code.dream.zchat.entity.res.groupfile.GroupFileChunkRes;
import code.dream.zchat.entity.res.groupfile.GroupFileListRes;
import code.dream.zchat.entity.res.groupfile.GroupFileRes;
import code.dream.zchat.entity.res.groupfile.GroupFileUploadSessionRes;
import code.dream.zchat.exception.AppException;
import code.dream.zchat.mapper.GroupFileFolderMapper;
import code.dream.zchat.mapper.GroupFileMapper;
import code.dream.zchat.mapper.GroupFileUploadMapper;
import code.dream.zchat.mapper.GroupMapper;
import code.dream.zchat.mapper.UserContactMapper;
import code.dream.zchat.service.impl.GroupFileServiceImpl;
import code.dream.zchat.utils.RedisUtils;
import code.dream.zchat.utils.UserContextUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.lang.reflect.Method;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import javax.imageio.ImageIO;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class GroupFileServiceImplTest {
    @Mock
    GroupMapper groupMapper;
    @Mock
    UserContactMapper userContactMapper;
    @Mock
    GroupFileMapper groupFileMapper;
    @Mock
    GroupFileFolderMapper groupFileFolderMapper;
    @Mock
    ChatFileService chatFileService;
    @Mock
    GroupFileUploadMapper groupFileUploadMapper;
    @Mock
    RedisUtils redisUtils;
    @Mock
    AppConfigProperties appConfigProperties;
    @Mock
    TransactionTemplate txTemplate;
    @TempDir
    Path tempDir;

    GroupFileServiceImpl service;
    Group group;

    @BeforeEach
    void setUp() {
        service = new GroupFileServiceImpl(groupMapper, userContactMapper, groupFileMapper,
                groupFileFolderMapper, chatFileService, groupFileUploadMapper, redisUtils, appConfigProperties,
                txTemplate);
        lenient().when(appConfigProperties.getFileFolder()).thenReturn(tempDir.toString());
        group = new Group();
        group.setGroupId("G1");
        group.setGroupName("g");
        group.setGroupOwnerId("U1");
        group.setStatus(GroupStatusEnum.NORMAL.getStatus());
        setUser("U1", "Alice");
    }

    @AfterEach
    void tearDown() {
        UserContextUtils.removeUser();
    }

    private void setUser(String userId, String nickname) {
        User user = new User();
        user.setUserId(userId);
        user.setNickname(nickname);
        UserContextUtils.setUser(user);
    }

    private UserContact member(String userId, String groupNickname) {
        UserContact c = new UserContact();
        c.setUserId(userId);
        c.setContactId("G1");
        c.setContactType(1);
        c.setStatus(UserContactStatusEnum.FRIEND.getStatus());
        c.setGroupNickname(groupNickname);
        return c;
    }

    private void stubMember() {
        lenient().when(groupMapper.selectById("G1")).thenReturn(group);
        lenient().when(groupMapper.selectByIdForUpdate("G1")).thenReturn(group);
        lenient().when(userContactMapper.findByUserIdAndContactId("U1", "G1"))
                .thenReturn(member("U1", "Boss"));
    }

    private GroupFile file(long id, String name, String uploader) {
        GroupFile f = new GroupFile();
        f.setId(id);
        f.setGroupId("G1");
        f.setFileId((int) (100 + id));
        f.setFileName(name);
        f.setFileSize(123L);
        f.setFileType(2);
        f.setUploaderId(uploader);
        f.setUploaderName("uploader");
        f.setCreateTime(1L);
        f.setUpdateTime(1L);
        return f;
    }

    private GroupFileFolder folder(long id, String name, String creator) {
        GroupFileFolder f = new GroupFileFolder();
        f.setId(id);
        f.setGroupId("G1");
        f.setFolderName(name);
        f.setCreatorId(creator);
        f.setCreatorName("creator");
        f.setCreateTime(1L);
        f.setUpdateTime(1L);
        return f;
    }

    private GroupFileRes fileRes(long id, String name, String uploader) {
        GroupFileRes r = new GroupFileRes();
        r.setId(id);
        r.setFileId((int) (100 + id));
        r.setFileName(name);
        r.setFileSize(123L);
        r.setFileType(2);
        r.setUploaderId(uploader);
        return r;
    }

    private InitGroupFileUploadReq initReq(String name, long size) {
        InitGroupFileUploadReq req = new InitGroupFileUploadReq();
        req.setGroupId("G1");
        req.setFileName(name);
        req.setFileSize(size);
        req.setFingerprint("fp");
        return req;
    }

    private GroupFileUpload session(String uploadId, int uploaded, int total, long fileSize) {
        GroupFileUpload s = new GroupFileUpload();
        s.setUploadId(uploadId);
        s.setGroupId("G1");
        s.setUserId("U1");
        s.setFileName("video.mp4");
        s.setFileSize(fileSize);
        s.setFileType(1);
        s.setChunkSize(2 * 1024 * 1024);
        s.setTotalChunks(total);
        s.setUploadedChunks(uploaded);
        s.setFingerprint("fp");
        s.setStatus(0);
        s.setCreateTime(1L);
        s.setUpdateTime(1L);
        s.setExpireTime(System.currentTimeMillis() + 24L * 60 * 60 * 1000);
        return s;
    }

    private MockMultipartFile chunkOf(int size) {
        byte[] bytes = new byte[size];
        Arrays.fill(bytes, (byte) 7);
        return new MockMultipartFile("chunk", "chunk", "application/octet-stream", bytes);
    }

    private CompleteGroupFileUploadReq completeReq(String uploadId) {
        CompleteGroupFileUploadReq req = new CompleteGroupFileUploadReq();
        req.setUploadId(uploadId);
        return req;
    }

    private void stubTxRunsCallback() {
        lenient().when(txTemplate.execute(any())).thenAnswer(inv ->
                ((TransactionCallback<?>) inv.getArgument(0)).doInTransaction(mock(TransactionStatus.class)));
    }

    private ChatFileService.PreparedFile preparedFor(File merged, String fileName, long size) {
        return new ChatFileService.PreparedFile(merged.getPath(), "hash", merged.getParent(),
                fileName, size, FileTypeEnum.getByExt(fileName));
    }

    private void stubDiscardDeletesTemp() {
        lenient().doAnswer(inv -> {
            Object p = inv.getArgument(0);
            if (p instanceof ChatFileService.PreparedFile prepared) {
                new File(prepared.tempPath()).delete();
            }
            return null;
        }).when(chatFileService).discard(any());
    }

    @Test
    void list_rejectsNonMemberDissolvedAndForeignFolder() {
        when(groupMapper.selectById("G1")).thenReturn(group);
        when(userContactMapper.findByUserIdAndContactId("U1", "G1")).thenReturn(null);
        assertThatThrownBy(() -> service.list("G1", null, 1, 20, null, null))
                .isInstanceOf(AppException.class).hasMessage("群聊不存在或你不在该群");

        group.setStatus(GroupStatusEnum.DISSOLVE.getStatus());
        when(userContactMapper.findByUserIdAndContactId("U1", "G1")).thenReturn(member("U1", null));
        assertThatThrownBy(() -> service.list("G1", null, 1, 20, null, null))
                .isInstanceOf(AppException.class).hasMessage("群聊不存在或你不在该群");

        group.setStatus(GroupStatusEnum.NORMAL.getStatus());
        when(groupFileFolderMapper.selectById(9L)).thenReturn(folder(9L, "x", "U2"));
        GroupFileFolder foreign = folder(9L, "x", "U2");
        foreign.setGroupId("G2");
        when(groupFileFolderMapper.selectById(9L)).thenReturn(foreign);
        assertThatThrownBy(() -> service.list("G1", 9L, 1, 20, null, null))
                .isInstanceOf(AppException.class).hasMessage("文件夹不存在");
    }

    @Test
    void list_escapesLikeAndUsesWhitelistedSort() {
        stubMember();
        group.setGroupOwnerId("U9");
        when(groupFileFolderMapper.selectByGroupId("G1")).thenReturn(List.of(folder(5L, "docs", "U1")));
        when(groupFileMapper.sumSizeByGroup("G1")).thenReturn(100L);
        when(groupFileMapper.countFiles("G1", null, false, null)).thenReturn(41L);
        GroupFileRes mine = fileRes(1L, "a.txt", "U1");
        GroupFileRes other = fileRes(2L, "b.txt", "U2");
        when(groupFileMapper.selectFileList("G1", null, false, null, "name_asc", 0, 20))
                .thenReturn(List.of(mine, other));

        GroupFileListRes res = service.list("G1", null, 1, 20, "name_asc", null);

        assertThat(res.getQuotaBytes()).isEqualTo(2L * 1024 * 1024 * 1024);
        assertThat(res.getUsedBytes()).isEqualTo(100L);
        assertThat(res.getFolders()).hasSize(1);
        assertThat(res.getFolders().get(0).getCanManage()).isTrue();
        assertThat(res.getFiles().getTotal()).isEqualTo(41L);
        assertThat(res.getFiles().getPages()).isEqualTo(3L);
        assertThat(res.getFiles().getHasMore()).isTrue();
        assertThat(res.getFiles().getList().get(0).getCanManage()).isTrue();
        assertThat(res.getFiles().getList().get(1).getCanManage()).isFalse();

        clearInvocations(groupFileMapper);
        when(groupFileMapper.countFiles("G1", null, true, "a\\%b\\_c\\\\d")).thenReturn(0L);
        GroupFileListRes searched = service.list("G1", null, 1, 20, "size_desc", " a%b_c\\d ");
        assertThat(searched.getFolders()).isEmpty();
        assertThat(searched.getFiles().getTotal()).isZero();
        verify(groupFileMapper).countFiles("G1", null, true, "a\\%b\\_c\\\\d");
        verify(groupFileMapper, never()).selectFileList(anyString(), any(), anyBoolean(), any(), anyString(), anyInt(), anyInt());
        verify(groupFileFolderMapper, times(1)).selectByGroupId("G1");
    }

    @Test
    void folder_createRenameDeleteEnforcesRules() {
        stubMember();
        for (String bad : List.of(" ", "a/b", "a\\b", "a\u0001b", "x".repeat(51))) {
            CreateGroupFolderReq req = new CreateGroupFolderReq();
            req.setGroupId("G1");
            req.setFolderName(bad);
            assertThatThrownBy(() -> service.createFolder(req)).isInstanceOf(AppException.class);
        }
        CreateGroupFolderReq dup = new CreateGroupFolderReq();
        dup.setGroupId("G1");
        dup.setFolderName("docs");
        doThrow(new DuplicateKeyException("dup")).when(groupFileFolderMapper).insert(any(GroupFileFolder.class));
        assertThatThrownBy(() -> service.createFolder(dup))
                .isInstanceOf(AppException.class).hasMessage("同名文件夹已存在");

        GroupFileFolder owned = folder(10L, "docs", "U2");
        when(groupFileFolderMapper.selectById(10L)).thenReturn(owned);

        GroupFileFolder other = folder(11L, "empty", "U1");
        when(groupFileFolderMapper.selectById(11L)).thenReturn(other);
        when(groupFileMapper.countFiles("G1", 11L, false, null)).thenReturn(1L, 0L);
        assertThatThrownBy(() -> service.deleteFolder(11L))
                .isInstanceOf(AppException.class).hasMessage("文件夹内还有文件，请先删除");
        service.deleteFolder(11L);
        verify(groupFileFolderMapper).deleteById(11L);

        setUser("U3", "Other");
        when(groupMapper.selectByIdForUpdate("G1")).thenReturn(group);
        when(userContactMapper.findByUserIdAndContactId("U3", "G1")).thenReturn(member("U3", null));
        when(groupFileFolderMapper.selectById(10L)).thenReturn(owned);
        RenameGroupFolderReq renameReq = new RenameGroupFolderReq();
        renameReq.setFolderName("new");
        assertThatThrownBy(() -> service.renameFolder(10L, renameReq))
                .isInstanceOf(AppException.class).hasMessage("无权操作该文件夹");
        assertThatThrownBy(() -> service.deleteFolder(10L))
                .isInstanceOf(AppException.class).hasMessage("无权操作该文件夹");
    }

    @Test
    void file_renamePreservesExtensionAndLength() {
        stubMember();
        GroupFile f = file(20L, "report.pdf", "U2");
        lenient().when(groupFileMapper.selectById(20L)).thenReturn(f);
        when(groupFileMapper.updateById(any(GroupFile.class))).thenReturn(1);

        for (String bad : List.of("new.txt", "new", "x".repeat(197) + ".txt", "new/report.pdf", "new\\report.pdf")) {
            RenameGroupFileReq req = new RenameGroupFileReq();
            req.setFileName(bad);
            assertThatThrownBy(() -> service.renameFile(20L, req)).isInstanceOf(AppException.class);
        }
        RenameGroupFileReq badCase = new RenameGroupFileReq();
        badCase.setFileName("report.PDF");
        assertThatThrownBy(() -> service.renameFile(20L, badCase))
                .isInstanceOf(AppException.class).hasMessage("不能修改文件扩展名");
        RenameGroupFileReq ok = new RenameGroupFileReq();
        ok.setFileName("New.pdf");
        GroupFileRes res = service.renameFile(20L, ok);
        assertThat(res.getFileName()).isEqualTo("New.pdf");
        assertThat(res.getCanManage()).isTrue();

        GroupFile noExt = file(21L, "readme", "U2");
        when(groupFileMapper.selectById(21L)).thenReturn(noExt);
        RenameGroupFileReq addExt = new RenameGroupFileReq();
        addExt.setFileName("readme.txt");
        assertThatThrownBy(() -> service.renameFile(21L, addExt))
                .isInstanceOf(AppException.class).hasMessage("不能修改文件扩展名");
        for (String dotName : List.of(".", "..")) {
            RenameGroupFileReq req = new RenameGroupFileReq();
            req.setFileName(dotName);
            assertThatThrownBy(() -> service.renameFile(21L, req))
                    .isInstanceOf(AppException.class).hasMessage("文件名不能包含特殊字符");
        }

        setUser("U3", "Other");
        when(groupMapper.selectByIdForUpdate("G1")).thenReturn(group);
        when(userContactMapper.findByUserIdAndContactId("U3", "G1")).thenReturn(member("U3", null));
        when(groupFileMapper.selectById(20L)).thenReturn(f);
        assertThatThrownBy(() -> service.renameFile(20L, ok))
                .isInstanceOf(AppException.class).hasMessage("无权操作该文件");
    }

    @Test
    void file_deleteDoesNotRemoveChatFileOrDisk() {
        stubMember();
        when(groupFileMapper.selectById(20L)).thenReturn(file(20L, "a.txt", "U2"));

        service.deleteFile(20L);

        verify(groupFileMapper).deleteById(20L);
        verifyNoInteractions(chatFileService);
    }

    @Test
    void writeOperationsAreTransactionalAndSeeLatestCommittedData() {
        Set<String> names = Set.of("createFolder", "renameFolder", "deleteFolder", "renameFile", "deleteFile");
        for (Method method : GroupFileServiceImpl.class.getDeclaredMethods()) {
            if (!names.contains(method.getName())) {
                continue;
            }
            Transactional tx = AnnotatedElementUtils.findMergedAnnotation(method, Transactional.class);
            assertThat(tx).as(method.getName()).isNotNull();
            assertThat(tx.isolation()).as(method.getName()).isEqualTo(Isolation.READ_COMMITTED);
        }
    }

    @Test
    void download_requiresCurrentMembership() {
        GroupFile f = file(30L, "a.txt", "U2");
        when(groupFileMapper.selectById(30L)).thenReturn(f);
        when(groupMapper.selectById("G1")).thenReturn(group);
        when(userContactMapper.findByUserIdAndContactId("U1", "G1")).thenReturn(null);
        assertThatThrownBy(() -> service.getFileForDownload(30L))
                .isInstanceOf(AppException.class).hasMessage("文件不存在");

        group.setStatus(GroupStatusEnum.DISSOLVE.getStatus());
        when(userContactMapper.findByUserIdAndContactId("U1", "G1")).thenReturn(member("U1", null));
        assertThatThrownBy(() -> service.getFileForDownload(30L))
                .isInstanceOf(AppException.class).hasMessage("文件不存在");

        group.setStatus(GroupStatusEnum.NORMAL.getStatus());
        GroupFileRes res = service.getFileForDownload(30L);
        assertThat(res.getFileName()).isEqualTo("a.txt");
        assertThat(res.getFileId()).isEqualTo(130);
    }

    @Test
    void init_createsSessionAndReservesQuota() {
        stubMember();
        long size = 15L * 1024 * 1024;
        when(groupFileUploadMapper.selectActiveForResume(eq("U1"), eq("G1"), isNull(),
                eq("movie.mp4"), eq(size), eq("fp"), anyLong())).thenReturn(null);
        when(redisUtils.tryAddQuota(anyString(), anyString(), anyLong(), anyLong(), anyLong()))
                .thenReturn(true);
        long before = System.currentTimeMillis();

        GroupFileUploadSessionRes res = service.initUpload(initReq("movie.mp4", size));

        ArgumentCaptor<GroupFileUpload> captor = ArgumentCaptor.forClass(GroupFileUpload.class);
        verify(groupFileUploadMapper).insert(captor.capture());
        GroupFileUpload saved = captor.getValue();
        assertThat(res.getUploadId()).isEqualTo(saved.getUploadId());
        assertThat(res.getChunkSize()).isEqualTo(2 * 1024 * 1024);
        assertThat(res.getTotalChunks()).isEqualTo(8);
        assertThat(res.getUploadedChunks()).isZero();
        assertThat(saved.getUserId()).isEqualTo("U1");
        assertThat(saved.getStatus()).isZero();
        assertThat(saved.getFileType()).isEqualTo(1);
        assertThat(saved.getExpireTime()).isBetween(
                before + 24L * 60 * 60 * 1000, System.currentTimeMillis() + 24L * 60 * 60 * 1000);
        verify(redisUtils).tryAddQuota("quota:upload:minute:U1",
                "quota:upload:minute:U1:refund:" + saved.getUploadId(),
                size, 300L * 1024 * 1024, 60L);
    }

    @Test
    void init_resumesSameFingerprintWithoutQuota() {
        stubMember();
        long size = 15L * 1024 * 1024;
        GroupFileUpload existing = session("upload-old", 2, 8, size);
        existing.setFileName("movie.mp4");
        when(groupFileUploadMapper.selectActiveForResume(eq("U1"), eq("G1"), any(),
                eq("movie.mp4"), eq(size), eq("fp"), anyLong())).thenReturn(existing);

        GroupFileUploadSessionRes res = service.initUpload(initReq("movie.mp4", size));

        assertThat(res.getUploadId()).isEqualTo("upload-old");
        assertThat(res.getUploadedChunks()).isEqualTo(2);
        verifyNoInteractions(redisUtils);
        verify(groupFileUploadMapper, never()).insert(any(GroupFileUpload.class));

        InitGroupFileUploadReq other = initReq("movie.mp4", size);
        other.setFingerprint("fp2");
        when(groupFileUploadMapper.selectActiveForResume(eq("U1"), eq("G1"), any(),
                eq("movie.mp4"), eq(size), eq("fp2"), anyLong())).thenReturn(null);
        when(redisUtils.tryAddQuota(anyString(), anyString(), anyLong(), anyLong(), anyLong()))
                .thenReturn(true);
        GroupFileUploadSessionRes created = service.initUpload(other);
        assertThat(created.getUploadId()).isNotEqualTo("upload-old");
        verify(redisUtils).tryAddQuota(anyString(), anyString(), eq(size), anyLong(), anyLong());
    }

    @Test
    void init_validatesBoundariesAndRefunds() {
        stubMember();
        lenient().when(groupFileUploadMapper.selectActiveForResume(anyString(), anyString(), any(),
                anyString(), anyLong(), anyString(), anyLong())).thenReturn(null);
        when(redisUtils.tryAddQuota(anyString(), anyString(), anyLong(), anyLong(), anyLong()))
                .thenReturn(true);

        GroupFileUploadSessionRes res = service.initUpload(initReq("v.mp4", 100_000_000L));
        assertThat(res.getTotalChunks()).isEqualTo(48);
        assertThatThrownBy(() -> service.initUpload(initReq("i.png", 50_000_001L)))
                .isInstanceOf(AppException.class).hasMessage("图片不能大于50MB");
        assertThatThrownBy(() -> service.initUpload(initReq("f.bin", 100_000_001L)))
                .isInstanceOf(AppException.class).hasMessage("文件不能大于100MB");
        assertThatThrownBy(() -> service.initUpload(initReq("a.txt", 0)))
                .isInstanceOf(AppException.class).hasMessage("文件不能为空");
        assertThatThrownBy(() -> service.initUpload(initReq("a.txt", -1)))
                .isInstanceOf(AppException.class).hasMessage("文件不能为空");

        when(userContactMapper.findByUserIdAndContactId("U1", "G1")).thenReturn(null);
        assertThatThrownBy(() -> service.initUpload(initReq("a.mp4", 100)))
                .isInstanceOf(AppException.class).hasMessage("群聊不存在或你不在该群");
        when(userContactMapper.findByUserIdAndContactId("U1", "G1")).thenReturn(member("U1", null));
        group.setStatus(GroupStatusEnum.DISSOLVE.getStatus());
        assertThatThrownBy(() -> service.initUpload(initReq("a.mp4", 100)))
                .isInstanceOf(AppException.class).hasMessage("群聊不存在或你不在该群");
        group.setStatus(GroupStatusEnum.NORMAL.getStatus());

        GroupFileFolder foreign = folder(9L, "x", "U2");
        foreign.setGroupId("G2");
        when(groupFileFolderMapper.selectById(9L)).thenReturn(foreign);
        InitGroupFileUploadReq badFolder = initReq("a.mp4", 100);
        badFolder.setFolderId(9L);
        assertThatThrownBy(() -> service.initUpload(badFolder))
                .isInstanceOf(AppException.class).hasMessage("文件夹不存在");

        clearInvocations(groupFileUploadMapper, redisUtils);
        doThrow(new RuntimeException("db")).when(groupFileUploadMapper).insert(any(GroupFileUpload.class));
        long size = 15L * 1024 * 1024;
        assertThatThrownBy(() -> service.initUpload(initReq("a.bin", size)))
                .isInstanceOf(RuntimeException.class);
        verify(redisUtils).refundQuota(eq("quota:upload:minute:U1"),
                startsWith("quota:upload:minute:U1:refund:"), eq(size));

        clearInvocations(groupFileUploadMapper, redisUtils);
        when(redisUtils.tryAddQuota(anyString(), anyString(), anyLong(), anyLong(), anyLong()))
                .thenReturn(false);
        assertThatThrownBy(() -> service.initUpload(initReq("a.bin", size)))
                .isInstanceOf(AppException.class).hasMessage("上传内容过多，请稍后再试");
        verify(groupFileUploadMapper, never()).insert(any(GroupFileUpload.class));
    }

    @Test
    void chunk_sequentialIdempotentOrderedAndSizes() throws Exception {
        stubMember();
        long fileSize = 2L * 1024 * 1024 + 10;
        GroupFileUpload s = session("up1", 0, 2, fileSize);
        when(groupFileUploadMapper.selectById("up1")).thenReturn(s);
        when(groupFileUploadMapper.selectByUploadIdForUpdate("up1")).thenReturn(s);

        MockMultipartFile first = chunkOf(2 * 1024 * 1024);
        GroupFileChunkRes r = service.uploadChunk("up1", 0, first);

        assertThat(r.getUploadedChunks()).isEqualTo(1);
        assertThat(Files.readAllBytes(tempDir.resolve("group_upload_temp/up1/0.part")))
                .isEqualTo(first.getBytes());
        assertThat(s.getUploadedChunks()).isEqualTo(1);
        assertThat(s.getExpireTime()).isGreaterThan(System.currentTimeMillis());
        verify(groupFileUploadMapper, times(1)).updateById(s);

        GroupFileChunkRes dup = service.uploadChunk("up1", 0, chunkOf(1));
        assertThat(dup.getUploadedChunks()).isEqualTo(1);
        assertThat(Files.readAllBytes(tempDir.resolve("group_upload_temp/up1/0.part")))
                .isEqualTo(first.getBytes());
        verify(groupFileUploadMapper, times(1)).updateById(s);

        assertThatThrownBy(() -> service.uploadChunk("up1", 3, chunkOf(10)))
                .isInstanceOf(AppException.class).hasMessage("分片索引不正确");
        assertThatThrownBy(() -> service.uploadChunk("up1", 1, chunkOf(9)))
                .isInstanceOf(AppException.class).hasMessage("分片大小不正确");
        assertThat(s.getUploadedChunks()).isEqualTo(1);

        GroupFileChunkRes last = service.uploadChunk("up1", 1, chunkOf(10));
        assertThat(last.getUploadedChunks()).isEqualTo(2);
        assertThat(Files.readAllBytes(tempDir.resolve("group_upload_temp/up1/1.part")))
                .hasSize(10);
        verify(groupFileUploadMapper, times(2)).updateById(s);

        GroupFileUpload s2 = session("up2", 0, 2, fileSize);
        when(groupFileUploadMapper.selectById("up2")).thenReturn(s2);
        when(groupFileUploadMapper.selectByUploadIdForUpdate("up2")).thenReturn(s2);
        assertThatThrownBy(() -> service.uploadChunk("up2", 1, chunkOf(10)))
                .isInstanceOf(AppException.class).hasMessage("分片顺序错误，请重新获取上传进度");
        assertThatThrownBy(() -> service.uploadChunk("up2", -1, chunkOf(10)))
                .isInstanceOf(AppException.class).hasMessage("分片索引不正确");
    }

    @Test
    void chunk_rejectsForeignExpiredCompletedNonMember() throws Exception {
        stubMember();
        long fileSize = 4L * 1024 * 1024;
        GroupFileUpload foreign = session("f", 0, 2, fileSize);
        foreign.setUserId("U2");
        when(groupFileUploadMapper.selectById("f")).thenReturn(foreign);
        assertThatThrownBy(() -> service.uploadChunk("f", 0, chunkOf(2 * 1024 * 1024)))
                .isInstanceOf(AppException.class).hasMessage("上传会话不存在或已过期");

        GroupFileUpload completed = session("c", 2, 2, fileSize);
        completed.setStatus(1);
        when(groupFileUploadMapper.selectById("c")).thenReturn(completed);
        when(groupFileUploadMapper.selectByUploadIdForUpdate("c")).thenReturn(completed);
        assertThatThrownBy(() -> service.uploadChunk("c", 0, chunkOf(2 * 1024 * 1024)))
                .isInstanceOf(AppException.class).hasMessage("上传会话不存在或已过期");

        GroupFileUpload expired = session("e", 0, 2, fileSize);
        expired.setExpireTime(System.currentTimeMillis() - 1);
        when(groupFileUploadMapper.selectById("e")).thenReturn(expired);
        when(groupFileUploadMapper.selectByUploadIdForUpdate("e")).thenReturn(expired);
        assertThatThrownBy(() -> service.uploadChunk("e", 0, chunkOf(2 * 1024 * 1024)))
                .isInstanceOf(AppException.class).hasMessage("上传会话不存在或已过期");

        GroupFileUpload active = session("m", 0, 2, fileSize);
        when(groupFileUploadMapper.selectById("m")).thenReturn(active);
        when(groupFileUploadMapper.selectByUploadIdForUpdate("m")).thenReturn(active);
        when(userContactMapper.findByUserIdAndContactId("U1", "G1")).thenReturn(null);
        assertThatThrownBy(() -> service.uploadChunk("m", 0, chunkOf(2 * 1024 * 1024)))
                .isInstanceOf(AppException.class).hasMessage("群聊不存在或你不在该群");
        when(userContactMapper.findByUserIdAndContactId("U1", "G1")).thenReturn(member("U1", null));
        group.setStatus(GroupStatusEnum.DISSOLVE.getStatus());
        assertThatThrownBy(() -> service.uploadChunk("m", 0, chunkOf(2 * 1024 * 1024)))
                .isInstanceOf(AppException.class).hasMessage("群聊不存在或你不在该群");
        group.setStatus(GroupStatusEnum.NORMAL.getStatus());

        MultipartFile bad = mock(MultipartFile.class);
        when(bad.getInputStream()).thenThrow(new IOException("io"));
        assertThatThrownBy(() -> service.uploadChunk("m", 0, bad))
                .isInstanceOf(AppException.class).hasMessage("文件保存失败");
        assertThat(active.getUploadedChunks()).isZero();
        verify(groupFileUploadMapper, never()).updateById(active);
    }

    // 上传分片必须先锁群行：群在读取会话后被解散时应立即拒绝，且不再锁上传会话
    @Test
    void chunk_locksGroupBeforeUploadSession() {
        stubMember();
        Group dissolved = new Group();
        dissolved.setGroupId("G1");
        dissolved.setStatus(GroupStatusEnum.DISSOLVE.getStatus());
        when(groupMapper.selectByIdForUpdate("G1")).thenReturn(dissolved);
        GroupFileUpload s = session("race", 0, 2, 4L * 1024 * 1024);
        when(groupFileUploadMapper.selectById("race")).thenReturn(s);

        assertThatThrownBy(() -> service.uploadChunk("race", 0, chunkOf(2 * 1024 * 1024)))
                .isInstanceOf(AppException.class).hasMessage("群聊不存在或你不在该群");
        verify(groupFileUploadMapper, never()).selectByUploadIdForUpdate("race");
    }

    @Test
    void cancel_activeDeletesSessionAndRefundsIdempotently() throws Exception {
        stubMember();
        long fileSize = 4L * 1024 * 1024;
        GroupFileUpload active = session("cancel1", 0, 2, fileSize);
        when(groupFileUploadMapper.selectByUploadIdForUpdate("cancel1")).thenReturn(active);
        File dir = tempDir.resolve("group_upload_temp/cancel1").toFile();
        assertThat(dir.mkdirs()).isTrue();
        Files.writeString(dir.toPath().resolve("0.part"), "x");
        CancelGroupFileUploadReq req = new CancelGroupFileUploadReq();
        req.setUploadId("cancel1");

        service.cancelUpload(req);

        verify(groupFileUploadMapper).deleteById("cancel1");
        verify(redisUtils).refundQuota("quota:upload:minute:U1",
                "quota:upload:minute:U1:refund:cancel1", fileSize);
        assertThat(dir).doesNotExist();

        clearInvocations(groupFileUploadMapper, redisUtils);
        GroupFileUpload done = session("done", 2, 2, fileSize);
        done.setStatus(1);
        when(groupFileUploadMapper.selectByUploadIdForUpdate("done")).thenReturn(done);
        req.setUploadId("done");
        service.cancelUpload(req);
        verify(groupFileUploadMapper, never()).deleteById("done");
        verifyNoInteractions(redisUtils);

        clearInvocations(groupFileUploadMapper, redisUtils);
        GroupFileUpload expired = session("expired", 0, 2, fileSize);
        expired.setExpireTime(System.currentTimeMillis() - 1);
        when(groupFileUploadMapper.selectByUploadIdForUpdate("expired")).thenReturn(expired);
        req.setUploadId("expired");
        service.cancelUpload(req);
        verify(groupFileUploadMapper, never()).deleteById("expired");
        verifyNoInteractions(redisUtils);

        clearInvocations(groupFileUploadMapper, redisUtils);
        GroupFileUpload foreign = session("foreign", 0, 2, fileSize);
        foreign.setUserId("U2");
        when(groupFileUploadMapper.selectByUploadIdForUpdate("foreign")).thenReturn(foreign);
        req.setUploadId("foreign");
        service.cancelUpload(req);
        verify(groupFileUploadMapper, never()).deleteById("foreign");
        verifyNoInteractions(redisUtils);

        clearInvocations(groupFileUploadMapper, redisUtils);
        when(groupFileUploadMapper.selectByUploadIdForUpdate("missing")).thenReturn(null);
        req.setUploadId("missing");
        service.cancelUpload(req);
        verify(groupFileUploadMapper, never()).deleteById("missing");
        verifyNoInteractions(redisUtils);
    }

    @Test
    void complete_mergesChunksCreatesGroupFileAndDeletesShards() throws Exception {
        stubMember();
        stubTxRunsCallback();
        GroupFileUpload s = session("c1", 3, 3, 10);
        s.setChunkSize(4);
        GroupFileUpload locked = session("c1", 3, 3, 10);
        locked.setChunkSize(4);
        when(groupFileUploadMapper.selectById("c1")).thenReturn(s);
        when(groupFileUploadMapper.selectByUploadIdForUpdate("c1")).thenReturn(locked);
        Path shardDir = tempDir.resolve("group_upload_temp/c1");
        Files.createDirectories(shardDir);
        Files.writeString(shardDir.resolve("0.part"), "abcd");
        Files.writeString(shardDir.resolve("1.part"), "efgh");
        Files.writeString(shardDir.resolve("2.part"), "ij");
        Path groupDir = tempDir.resolve("group_files");
        Files.createDirectories(groupDir);
        when(groupFileMapper.sumSizeByGroup("G1")).thenReturn(0L);
        lenient().when(chatFileService.prepare(any(File.class), eq("video.mp4"),
                eq(FileTypeEnum.VIDEO), eq("group_files")))
                .thenAnswer(inv -> preparedFor(inv.getArgument(0), "video.mp4", 10));
        ChatFile cf = new ChatFile();
        cf.setId(11);
        when(chatFileService.savePrepared(any(ChatFileService.PreparedFile.class))).thenReturn(cf);
        when(groupFileMapper.insert(any(GroupFile.class))).thenAnswer(inv -> {
            ((GroupFile) inv.getArgument(0)).setId(100L);
            return 1;
        });

        GroupFileRes res = service.completeUpload(completeReq("c1"));

        assertThat(res.getId()).isEqualTo(100L);
        assertThat(res.getFileId()).isEqualTo(11);
        assertThat(res.getUploaderName()).isEqualTo("Boss");
        assertThat(res.getCanManage()).isTrue();
        ArgumentCaptor<File> mergedCaptor = ArgumentCaptor.forClass(File.class);
        verify(chatFileService).prepare(mergedCaptor.capture(), eq("video.mp4"),
                eq(FileTypeEnum.VIDEO), eq("group_files"));
        File merged = mergedCaptor.getValue();
        assertThat(merged.getParentFile().getName()).isEqualTo("group_files");
        assertThat(merged.getName()).startsWith(".upload_");
        assertThat(Files.readString(merged.toPath())).isEqualTo("abcdefghij");
        verify(groupFileMapper).insert(any(GroupFile.class));
        assertThat(locked.getStatus()).isEqualTo(1);
        assertThat(locked.getResultFileId()).isEqualTo(100L);
        verify(groupFileUploadMapper).updateById(locked);
        verify(chatFileService).discard(any(ChatFileService.PreparedFile.class));
        assertThat(shardDir).doesNotExist();
    }

    // 群文件图片同样拦截小文件超大分辨率，并清理合并临时文件
    @Test
    void complete_rejectsOversizedImageDimensions() throws Exception {
        stubMember();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(8193, 1, BufferedImage.TYPE_INT_RGB), "png", out);
        byte[] image = out.toByteArray();
        GroupFileUpload s = session("bomb", 1, 1, image.length);
        s.setFileName("bomb.png");
        s.setFileType(0);
        when(groupFileUploadMapper.selectById("bomb")).thenReturn(s);
        Path shardDir = tempDir.resolve("group_upload_temp/bomb");
        Files.createDirectories(shardDir);
        Files.write(shardDir.resolve("0.part"), image);

        assertThatThrownBy(() -> service.completeUpload(completeReq("bomb")))
                .isInstanceOf(AppException.class)
                .hasMessage("图片尺寸不能超过8192x8192");
        verify(chatFileService, never()).prepare(any(File.class), anyString(), any(FileTypeEnum.class), anyString());
        try (var files = Files.list(tempDir.resolve("group_files"))) {
            assertThat(files.filter(p -> p.getFileName().toString().startsWith(".upload_"))).isEmpty();
        }
    }

    @Test
    void complete_enforcesQuotaBoundary() throws Exception {
        stubMember();
        stubTxRunsCallback();
        long quota = 2L * 1024 * 1024 * 1024;
        Path groupDir = tempDir.resolve("group_files");
        Files.createDirectories(groupDir);
        GroupFileUpload ok = session("qok", 1, 1, 1);
        ok.setChunkSize(1);
        ok.setFileName("a.bin");
        ok.setFileType(2);
        GroupFileUpload okLocked = session("qok", 1, 1, 1);
        okLocked.setChunkSize(1);
        okLocked.setFileName("a.bin");
        okLocked.setFileType(2);
        GroupFileUpload bad = session("qbad", 1, 1, 1);
        bad.setChunkSize(1);
        bad.setFileName("a.bin");
        bad.setFileType(2);
        GroupFileUpload badLocked = session("qbad", 1, 1, 1);
        badLocked.setChunkSize(1);
        badLocked.setFileName("a.bin");
        badLocked.setFileType(2);
        for (String id : List.of("qok", "qbad")) {
            Path d = tempDir.resolve("group_upload_temp/" + id);
            Files.createDirectories(d);
            Files.writeString(d.resolve("0.part"), "x");
        }
        when(groupFileUploadMapper.selectById("qok")).thenReturn(ok);
        when(groupFileUploadMapper.selectByUploadIdForUpdate("qok")).thenReturn(okLocked);
        when(groupFileUploadMapper.selectById("qbad")).thenReturn(bad);
        when(groupFileUploadMapper.selectByUploadIdForUpdate("qbad")).thenReturn(badLocked);
        when(groupFileMapper.sumSizeByGroup("G1")).thenReturn(quota - 1, quota);
        when(chatFileService.prepare(any(File.class), eq("a.bin"), eq(FileTypeEnum.FILE), eq("group_files")))
                .thenAnswer(inv -> preparedFor(inv.getArgument(0), "a.bin", 1));
        ChatFile cf = new ChatFile();
        cf.setId(11);
        when(chatFileService.savePrepared(any(ChatFileService.PreparedFile.class))).thenReturn(cf);
        when(groupFileMapper.insert(any(GroupFile.class))).thenAnswer(inv -> {
            ((GroupFile) inv.getArgument(0)).setId(100L);
            return 1;
        });

        assertThat(service.completeUpload(completeReq("qok")).getId()).isEqualTo(100L);
        assertThatThrownBy(() -> service.completeUpload(completeReq("qbad")))
                .isInstanceOf(AppException.class).hasMessage("群文件空间不足，请清理后再上传");

        verify(chatFileService, times(1)).savePrepared(any(ChatFileService.PreparedFile.class));
        verify(chatFileService, times(2)).discard(any(ChatFileService.PreparedFile.class));
        verify(groupFileUploadMapper, never()).updateById(badLocked);
        verify(groupFileMapper, times(1)).insert(any(GroupFile.class));
        assertThat(tempDir.resolve("group_upload_temp/qbad")).exists();
    }

    @Test
    void complete_validatesCompletenessExpiryMembershipAndDirectory() throws Exception {
        stubMember();
        stubTxRunsCallback();
        Path groupDir = tempDir.resolve("group_files");
        Files.createDirectories(groupDir);
        lenient().when(chatFileService.prepare(any(File.class), anyString(), any(FileTypeEnum.class),
                anyString())).thenAnswer(inv -> preparedFor(inv.getArgument(0), "video.mp4", 1));

        GroupFileUpload incomplete = session("inc", 1, 2, 10);
        incomplete.setChunkSize(4);
        when(groupFileUploadMapper.selectById("inc")).thenReturn(incomplete);
        assertThatThrownBy(() -> service.completeUpload(completeReq("inc")))
                .isInstanceOf(AppException.class).hasMessage("上传尚未完成");
        verifyNoInteractions(chatFileService);

        GroupFileUpload expired = session("exp", 1, 1, 1);
        expired.setChunkSize(1);
        expired.setExpireTime(System.currentTimeMillis() - 1);
        when(groupFileUploadMapper.selectById("exp")).thenReturn(expired);
        assertThatThrownBy(() -> service.completeUpload(completeReq("exp")))
                .isInstanceOf(AppException.class).hasMessage("上传会话不存在或已过期");

        GroupFileUpload lockExpOuter = session("lockExp", 1, 1, 1);
        lockExpOuter.setChunkSize(1);
        GroupFileUpload lockExpInner = session("lockExp", 1, 1, 1);
        lockExpInner.setChunkSize(1);
        Path lockExpDir = tempDir.resolve("group_upload_temp/lockExp");
        Files.createDirectories(lockExpDir);
        Files.writeString(lockExpDir.resolve("0.part"), "x");
        when(groupFileUploadMapper.selectById("lockExp")).thenReturn(lockExpOuter);
        when(groupFileUploadMapper.selectByUploadIdForUpdate("lockExp")).thenAnswer(inv -> {
            lockExpInner.setExpireTime(System.currentTimeMillis() - 1);
            return lockExpInner;
        });
        assertThatThrownBy(() -> service.completeUpload(completeReq("lockExp")))
                .isInstanceOf(AppException.class).hasMessage("上传会话不存在或已过期");
        verify(groupFileUploadMapper, never()).updateById(lockExpInner);

        GroupFileUpload memberGone = session("memberGone", 1, 1, 1);
        memberGone.setChunkSize(1);
        Path memberGoneDir = tempDir.resolve("group_upload_temp/memberGone");
        Files.createDirectories(memberGoneDir);
        Files.writeString(memberGoneDir.resolve("0.part"), "x");
        when(groupFileUploadMapper.selectById("memberGone")).thenReturn(memberGone);
        when(userContactMapper.findByUserIdAndContactId("U1", "G1"))
                .thenReturn(member("U1", null), (UserContact) null);
        assertThatThrownBy(() -> service.completeUpload(completeReq("memberGone")))
                .isInstanceOf(AppException.class).hasMessage("群聊不存在或你不在该群");

        GroupFileUpload dirGone = session("dirGone", 1, 1, 1);
        dirGone.setChunkSize(1);
        dirGone.setFolderId(9L);
        Path dirGoneDir = tempDir.resolve("group_upload_temp/dirGone");
        Files.createDirectories(dirGoneDir);
        Files.writeString(dirGoneDir.resolve("0.part"), "x");
        when(userContactMapper.findByUserIdAndContactId("U1", "G1")).thenReturn(member("U1", null));
        when(groupFileUploadMapper.selectById("dirGone")).thenReturn(dirGone);
        when(groupFileFolderMapper.selectById(9L)).thenReturn(folder(9L, "docs", "U1"), (GroupFileFolder) null);
        assertThatThrownBy(() -> service.completeUpload(completeReq("dirGone")))
                .isInstanceOf(AppException.class).hasMessage("文件夹不存在");

        verify(groupFileMapper, never()).insert(any(GroupFile.class));
    }

    @Test
    void complete_concurrentLaterArrivalDiscardsItsPreparedAndReturnsExisting() throws Exception {
        stubMember();
        stubTxRunsCallback();
        stubDiscardDeletesTemp();
        GroupFileUpload outer = session("conc", 1, 1, 1);
        outer.setChunkSize(1);
        GroupFileUpload lockedDone = session("conc", 1, 1, 1);
        lockedDone.setChunkSize(1);
        lockedDone.setStatus(1);
        lockedDone.setResultFileId(77L);
        Path shardDir = tempDir.resolve("group_upload_temp/conc");
        Files.createDirectories(shardDir);
        Files.writeString(shardDir.resolve("0.part"), "x");
        Path groupDir = tempDir.resolve("group_files");
        Files.createDirectories(groupDir);
        when(groupFileUploadMapper.selectById("conc")).thenReturn(outer);
        when(groupFileUploadMapper.selectByUploadIdForUpdate("conc")).thenReturn(lockedDone);
        when(chatFileService.prepare(any(File.class), eq("video.mp4"),
                eq(FileTypeEnum.VIDEO), eq("group_files")))
                .thenAnswer(inv -> preparedFor(inv.getArgument(0), "video.mp4", 1));
        GroupFile existing = file(77L, "video.mp4", "U1");
        when(groupFileMapper.selectById(77L)).thenReturn(existing);

        GroupFileRes res = service.completeUpload(completeReq("conc"));

        assertThat(res.getId()).isEqualTo(77L);
        verify(chatFileService).discard(any(ChatFileService.PreparedFile.class));
        verify(chatFileService, never()).savePrepared(any());
        verify(groupFileMapper, never()).insert(any(GroupFile.class));
        verify(groupFileUploadMapper, never()).updateById(any(GroupFileUpload.class));
        try (var files = Files.list(groupDir)) {
            assertThat(files.noneMatch(p -> p.getFileName().toString().startsWith(".upload_"))).isTrue();
        }
    }

    @Test
    void complete_retryAfterSuccessDoesNotMergeAgain() throws Exception {
        stubMember();
        GroupFileUpload done = session("done", 1, 1, 1);
        done.setChunkSize(1);
        done.setStatus(1);
        done.setResultFileId(88L);
        when(groupFileUploadMapper.selectById("done")).thenReturn(done);
        when(groupFileMapper.selectById(88L)).thenReturn(file(88L, "video.mp4", "U2"));

        GroupFileRes res = service.completeUpload(completeReq("done"));
        assertThat(res.getId()).isEqualTo(88L);
        verifyNoInteractions(chatFileService, txTemplate);
        verify(groupFileUploadMapper, never()).selectByUploadIdForUpdate(anyString());

        GroupFileUpload missing = session("missingDone", 1, 1, 1);
        missing.setChunkSize(1);
        missing.setStatus(1);
        missing.setResultFileId(89L);
        when(groupFileUploadMapper.selectById("missingDone")).thenReturn(missing);
        when(groupFileMapper.selectById(89L)).thenReturn(null);
        assertThatThrownBy(() -> service.completeUpload(completeReq("missingDone")))
                .isInstanceOf(AppException.class).hasMessage("文件不存在");

        GroupFileUpload left = session("left", 1, 1, 1);
        left.setChunkSize(1);
        left.setStatus(1);
        left.setResultFileId(88L);
        when(groupFileUploadMapper.selectById("left")).thenReturn(left);
        when(userContactMapper.findByUserIdAndContactId("U1", "G1")).thenReturn(null);
        assertThatThrownBy(() -> service.completeUpload(completeReq("left")))
                .isInstanceOf(AppException.class).hasMessage("群聊不存在或你不在该群");
    }

    @Test
    void complete_failureKeepsShardsAndSessionAndDiscardsPrepared() throws Exception {
        stubMember();
        stubDiscardDeletesTemp();
        GroupFileUpload outer = session("fail", 1, 1, 1);
        outer.setChunkSize(1);
        Path shardDir = tempDir.resolve("group_upload_temp/fail");
        Files.createDirectories(shardDir);
        Files.writeString(shardDir.resolve("0.part"), "x");
        Path groupDir = tempDir.resolve("group_files");
        Files.createDirectories(groupDir);
        when(groupFileUploadMapper.selectById("fail")).thenReturn(outer);
        when(chatFileService.prepare(any(File.class), eq("video.mp4"),
                eq(FileTypeEnum.VIDEO), eq("group_files")))
                .thenAnswer(inv -> preparedFor(inv.getArgument(0), "video.mp4", 1));
        when(txTemplate.execute(any())).thenThrow(new RuntimeException("db"));

        assertThatThrownBy(() -> service.completeUpload(completeReq("fail")))
                .isInstanceOf(RuntimeException.class).hasMessage("db");

        verify(chatFileService).discard(any(ChatFileService.PreparedFile.class));
        verify(chatFileService, never()).savePrepared(any());
        assertThat(outer.getStatus()).isZero();
        assertThat(shardDir).exists();
        ArgumentCaptor<File> mergedCaptor = ArgumentCaptor.forClass(File.class);
        verify(chatFileService).prepare(mergedCaptor.capture(), eq("video.mp4"),
                eq(FileTypeEnum.VIDEO), eq("group_files"));
        File merged = mergedCaptor.getValue();
        assertThat(merged.getParentFile().getName()).isEqualTo("group_files");
        assertThat(merged.getName()).startsWith(".upload_");
        assertThat(merged).doesNotExist();
    }

    @Test
    void cleanupExpiredUploads_refundsOnlyActiveAndSkipsChanged() throws Exception {
        long now = System.currentTimeMillis();
        GroupFileUpload active = session("oldActive", 0, 2, 10);
        active.setExpireTime(now - 1);
        GroupFileUpload completed = session("oldDone", 2, 2, 10);
        completed.setExpireTime(now - 1);
        completed.setStatus(1);
        GroupFileUpload changed = session("nowDone", 0, 2, 10);
        changed.setExpireTime(now - 1);
        changed.setStatus(1);
        GroupFileUpload notExpired = session("notExpired", 0, 2, 10);
        notExpired.setExpireTime(now + 10_000);
        Path activeDir = tempDir.resolve("group_upload_temp/oldActive");
        Files.createDirectories(activeDir);
        Files.writeString(activeDir.resolve("0.part"), "x");
        Path doneDir = tempDir.resolve("group_upload_temp/oldDone");
        Files.createDirectories(doneDir);
        Files.writeString(doneDir.resolve("0.part"), "x");
        when(groupFileUploadMapper.selectExpiredUploadIds(now, 100))
                .thenReturn(List.of("oldActive", "oldDone", "nowDone", "notExpired"));
        when(groupFileUploadMapper.selectByUploadIdForUpdate("oldActive")).thenReturn(active);
        when(groupFileUploadMapper.selectByUploadIdForUpdate("oldDone")).thenReturn(completed);
        when(groupFileUploadMapper.selectByUploadIdForUpdate("nowDone")).thenReturn(changed);
        when(groupFileUploadMapper.selectByUploadIdForUpdate("notExpired")).thenReturn(notExpired);
        when(groupFileUploadMapper.deleteById("oldActive")).thenReturn(1);
        when(groupFileUploadMapper.deleteById("oldDone")).thenReturn(1);
        when(groupFileUploadMapper.deleteById("nowDone")).thenReturn(1);

        service.cleanupExpiredUploads(now);

        verify(groupFileUploadMapper).deleteById("oldActive");
        verify(groupFileUploadMapper).deleteById("oldDone");
        verify(groupFileUploadMapper).deleteById("nowDone");
        verify(groupFileUploadMapper, never()).deleteById("notExpired");
        verify(redisUtils).refundQuota(anyString(), anyString(), anyLong());
        verify(redisUtils, times(1)).refundQuota(anyString(), anyString(), anyLong());
        verify(groupFileUploadMapper, times(1)).selectExpiredUploadIds(now, 100);
        assertThat(activeDir).doesNotExist();
        assertThat(doneDir).exists();
    }
}
