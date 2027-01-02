package code.dream.zchat.service;

import code.dream.zchat.config.AppConfigProperties;
import code.dream.zchat.entity.enums.FileTypeEnum;
import code.dream.zchat.entity.po.ChatFile;
import code.dream.zchat.exception.AppException;
import code.dream.zchat.mapper.ChatFileMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ChatFileServiceTest {

    @Mock
    ChatFileMapper chatFileMapper;

    @TempDir
    Path tempDir;

    ChatFileService service;

    @BeforeEach
    void setUp() {
        AppConfigProperties props = new AppConfigProperties();
        props.setFileFolder(tempDir.toString());
        service = new ChatFileService(chatFileMapper, props);
    }

    @AfterEach
    void clearTx() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    private MockMultipartFile file() {
        return new MockMultipartFile("file", "a.txt", "text/plain", "hello".getBytes());
    }

    // 已存在相同哈希/大小且目标扩展名文件已存在：复用记录，不新增文件
    @Test
    void duplicateReturnsExistingWithoutWrite() throws Exception {
        Path dir = tempDir.resolve("messages");
        Files.createDirectories(dir);
        Files.write(dir.resolve("9.txt"), "hello".getBytes());
        ChatFile existing = new ChatFile();
        existing.setId(9);
        when(chatFileMapper.getByHashAndSizeForUpdate(anyString(), anyLong())).thenReturn(existing);

        ChatFile res = service.savePrepared(service.prepare(file(), FileTypeEnum.FILE, "messages"));

        assertThat(res.getId()).isEqualTo(9);
        verify(chatFileMapper, never()).insert(any(ChatFile.class));
        try (var files = Files.list(dir)) {
            assertThat(files.count()).isEqualTo(1);
            assertThat(Files.exists(dir.resolve("9.txt"))).isTrue();
        }
    }

    // 同字节不同扩展名：旧记录目录下补一个别名文件，避免新消息 URL 404
    @Test
    void duplicateWithDifferentExtensionCreatesAlias() throws Exception {
        Path dir = tempDir.resolve("messages");
        Files.createDirectories(dir);
        Files.write(dir.resolve("9.jpg"), "hello".getBytes());
        ChatFile existing = new ChatFile();
        existing.setId(9);
        when(chatFileMapper.getByHashAndSizeForUpdate(anyString(), anyLong())).thenReturn(existing);
        MockMultipartFile jpeg = new MockMultipartFile("file", "b.jpeg", "image/jpeg", "hello".getBytes());

        ChatFile res = service.savePrepared(service.prepare(jpeg, FileTypeEnum.IMAGE, "messages"));

        assertThat(res.getId()).isEqualTo(9);
        assertThat(Files.exists(dir.resolve("9.jpg"))).isTrue();
        assertThat(Files.exists(dir.resolve("9.jpeg"))).isTrue();
        assertThat(Files.readString(dir.resolve("9.jpeg"))).isEqualTo("hello");
    }

    // 复用已有记录补出的别名文件即使事务回滚也不能删除，避免误删并发提交引用的文件
    @Test
    void duplicateAliasRollbackKeepsFile() throws Exception {
        TransactionSynchronizationManager.initSynchronization();
        Path dir = tempDir.resolve("messages");
        Files.createDirectories(dir);
        Files.write(dir.resolve("9.jpg"), "hello".getBytes());
        ChatFile existing = new ChatFile();
        existing.setId(9);
        when(chatFileMapper.getByHashAndSizeForUpdate(anyString(), anyLong())).thenReturn(existing);
        MockMultipartFile jpeg = new MockMultipartFile("file", "b.jpeg", "image/jpeg", "hello".getBytes());

        service.savePrepared(service.prepare(jpeg, FileTypeEnum.IMAGE, "messages"));
        Path alias = dir.resolve("9.jpeg");
        assertThat(Files.exists(alias)).isTrue();

        List<TransactionSynchronization> syncs = TransactionSynchronizationManager.getSynchronizations();
        syncs.forEach(s -> s.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));

        assertThat(Files.exists(alias)).isTrue();
    }

    // 新文件在事务回滚时删除落盘文件
    @Test
    void rollbackDeletesSavedFile() throws Exception {
        TransactionSynchronizationManager.initSynchronization();
        when(chatFileMapper.getByHashAndSizeForUpdate(anyString(), anyLong())).thenReturn(null);
        when(chatFileMapper.insert(any(ChatFile.class))).thenAnswer(inv -> {
            ((ChatFile) inv.getArgument(0)).setId(1);
            return 1;
        });

        service.savePrepared(service.prepare(file(), FileTypeEnum.FILE, "messages"));
        // 写临时文件时计算的 MD5 正确传给去重查询
        verify(chatFileMapper).getByHashAndSizeForUpdate("5d41402abc4b2a76b9719d911017c592", 5L);
        Path saved = tempDir.resolve("messages").resolve("1.txt");
        assertThat(Files.exists(saved)).isTrue();

        List<TransactionSynchronization> syncs = TransactionSynchronizationManager.getSynchronizations();
        syncs.forEach(s -> s.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));

        assertThat(Files.exists(saved)).isFalse();
    }

    // 并发撞唯一键时复用已存在记录，并清掉临时文件
    @Test
    void duplicateKeyRaceCleansTempFile() throws Exception {
        ChatFile locked = new ChatFile();
        locked.setId(7);
        // 第一次查询不存在 -> 插入撞唯一键 -> 锁定读拿到并发插入的记录
        when(chatFileMapper.getByHashAndSizeForUpdate(anyString(), anyLong())).thenReturn(null, locked);
        when(chatFileMapper.insert(any(ChatFile.class))).thenThrow(new DuplicateKeyException("dup"));

        ChatFile res = service.savePrepared(service.prepare(file(), FileTypeEnum.FILE, "messages"));

        assertThat(res.getId()).isEqualTo(7);
        try (var files = Files.list(tempDir.resolve("messages"))) {
            var names = files.map(p -> p.getFileName().toString()).toList();
            assertThat(names).containsExactly("7.txt");
        }
    }

    // 并发撞唯一键但查不到记录时报错，不留下临时文件
    @Test
    void duplicateKeyWithoutRecordFails() throws Exception {
        when(chatFileMapper.getByHashAndSizeForUpdate(anyString(), anyLong())).thenReturn(null);
        when(chatFileMapper.insert(any(ChatFile.class))).thenThrow(new DuplicateKeyException("dup"));

        assertThatThrownBy(() -> service.savePrepared(service.prepare(file(), FileTypeEnum.FILE, "messages")))
                .isInstanceOf(AppException.class);
        try (var files = Files.list(tempDir.resolve("messages"))) {
            assertThat(files.count()).isZero();
        }
    }

    // 准备阶段就清洗特殊后缀，落盘名与消息文件名保持一致
    @Test
    void specialExtensionIsSanitizedBeforeSaving() throws Exception {
        when(chatFileMapper.getByHashAndSizeForUpdate(anyString(), anyLong())).thenReturn(null);
        when(chatFileMapper.insert(any(ChatFile.class))).thenAnswer(inv -> {
            ((ChatFile) inv.getArgument(0)).setId(3);
            return 1;
        });
        MockMultipartFile file = new MockMultipartFile("file", "report.a-b",
                "application/octet-stream", "hello".getBytes());

        ChatFileService.PreparedFile prepared = service.prepare(file, FileTypeEnum.FILE, "messages");
        ChatFile saved = service.savePrepared(prepared);

        assertThat(prepared.originalFilename()).isEqualTo("report");
        assertThat(saved.getId()).isEqualTo(3);
        assertThat(Files.exists(tempDir.resolve("messages").resolve("3"))).isTrue();
    }

    // 已合并落盘的临时文件可直接计算哈希并复用去重保存流程
    @Test
    void prepareFromExistingFileHashesAndSaves() throws Exception {
        Files.createDirectories(tempDir.resolve("group_files"));
        Path merged = tempDir.resolve("merged.tmp");
        Files.writeString(merged, "hello");
        when(chatFileMapper.getByHashAndSizeForUpdate(anyString(), anyLong())).thenReturn(null);
        when(chatFileMapper.insert(any(ChatFile.class))).thenAnswer(inv -> {
            ((ChatFile) inv.getArgument(0)).setId(2);
            return 1;
        });

        ChatFileService.PreparedFile prepared =
                service.prepare(merged.toFile(), "b.txt", FileTypeEnum.FILE, "group_files");
        ChatFile saved = service.savePrepared(prepared);

        assertThat(prepared.hash()).isEqualTo("5d41402abc4b2a76b9719d911017c592");
        assertThat(prepared.originalFilename()).isEqualTo("b.txt");
        assertThat(saved.getId()).isEqualTo(2);
        assertThat(Files.exists(tempDir.resolve("group_files").resolve("2.txt"))).isTrue();
    }

    // 临时文件已不存在时给出统一保存失败提示
    @Test
    void prepareFromMissingFileFails() {
        Path missing = tempDir.resolve("missing.tmp");

        assertThatThrownBy(() -> service.prepare(missing.toFile(), "b.txt", FileTypeEnum.FILE, "group_files"))
                .isInstanceOf(AppException.class)
                .hasMessage("文件保存失败");
    }
}
