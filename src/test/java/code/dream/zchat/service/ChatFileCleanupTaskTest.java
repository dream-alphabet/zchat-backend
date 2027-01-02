package code.dream.zchat.service;

import code.dream.zchat.config.AppConfigProperties;
import code.dream.zchat.mapper.ChatFileMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ChatFileCleanupTaskTest {

    @Mock
    ChatFileMapper chatFileMapper;
    @Mock
    IGroupFileService groupFileService;

    @TempDir
    Path tempDir;

    // 没有孤儿时直接结束，不列目录、不删除任何文件
    @Test
    void noOrphansDoesNotScanOrDelete() throws Exception {
        AppConfigProperties props = new AppConfigProperties();
        props.setFileFolder(tempDir.toString());
        ChatFileCleanupTask task = new ChatFileCleanupTask(chatFileMapper, props, groupFileService);
        Path messages = Files.createDirectories(tempDir.resolve("messages"));
        Path file = Files.write(messages.resolve("7.jpg"), new byte[]{1});
        when(chatFileMapper.selectOrphanIds(500)).thenReturn(List.of());

        task.cleanupOrphans();

        assertThat(file).exists();
        verify(chatFileMapper, times(0)).deleteOrphanById(any());
    }

    // 只删除无引用的文件及其磁盘文件，不误删同前缀的其他文件
    @Test
    void deletesOrphanRowAndDiskFilesOnly() throws Exception {
        AppConfigProperties props = new AppConfigProperties();
        props.setFileFolder(tempDir.toString());
        ChatFileCleanupTask task = new ChatFileCleanupTask(chatFileMapper, props, groupFileService);
        Path messages = Files.createDirectories(tempDir.resolve("messages"));
        Path moments = Files.createDirectories(tempDir.resolve("moments"));
        Path video = Files.write(messages.resolve("5.mp4"), new byte[]{1});
        Path cover = Files.write(messages.resolve("5_cover.jpg"), new byte[]{2});
        Path alias = Files.write(moments.resolve("5.png"), new byte[]{3});
        Path other = Files.write(messages.resolve("15.mp4"), new byte[]{4});
        when(chatFileMapper.selectOrphanIds(500)).thenReturn(List.of(5), List.of());
        when(chatFileMapper.deleteOrphanById(5)).thenReturn(1);

        task.cleanupOrphans();

        assertThat(video).doesNotExist();
        assertThat(cover).doesNotExist();
        assertThat(alias).doesNotExist();
        assertThat(other).exists();
        verify(chatFileMapper, times(1)).deleteOrphanById(5);
    }

    // 并发产生新引用导致删除影响 0 行时不能删除磁盘文件
    @Test
    void keepsDiskFilesWhenRowNoLongerOrphan() throws Exception {
        AppConfigProperties props = new AppConfigProperties();
        props.setFileFolder(tempDir.toString());
        ChatFileCleanupTask task = new ChatFileCleanupTask(chatFileMapper, props, groupFileService);
        Path messages = Files.createDirectories(tempDir.resolve("messages"));
        Path file = Files.write(messages.resolve("8.txt"), new byte[]{1});
        when(chatFileMapper.selectOrphanIds(500)).thenReturn(List.of(8));
        when(chatFileMapper.deleteOrphanById(8)).thenReturn(0);

        task.cleanupOrphans();

        assertThat(file).exists();
    }

    @Test
    void deletesExtensionlessOrphanFile() throws Exception {
        AppConfigProperties props = new AppConfigProperties();
        props.setFileFolder(tempDir.toString());
        ChatFileCleanupTask task = new ChatFileCleanupTask(chatFileMapper, props, groupFileService);
        Path messages = Files.createDirectories(tempDir.resolve("messages"));
        Path file = Files.write(messages.resolve("9"), new byte[]{1});
        when(chatFileMapper.selectOrphanIds(500)).thenReturn(List.of(9), List.of());
        when(chatFileMapper.deleteOrphanById(9)).thenReturn(1);

        task.cleanupOrphans();

        assertThat(file).doesNotExist();
    }

    // 超过 1 天的临时文件要清理，正在写入的新临时文件和正式文件不能误删
    @Test
    void deletesOnlyStaleTempFiles() throws Exception {
        AppConfigProperties props = new AppConfigProperties();
        props.setFileFolder(tempDir.toString());
        ChatFileCleanupTask task = new ChatFileCleanupTask(chatFileMapper, props, groupFileService);
        Path messages = Files.createDirectories(tempDir.resolve("messages"));
        Path moments = Files.createDirectories(tempDir.resolve("moments"));
        Path background = Files.createDirectories(tempDir.resolve("moments_background"));
        Path avatar = Files.createDirectories(tempDir.resolve("avatar"));
        long old = System.currentTimeMillis() - 2 * 24 * 60 * 60 * 1000L;
        Path oldUpload = Files.write(messages.resolve(".upload_abc-123.tmp"), new byte[]{1});
        Path oldCover = Files.write(messages.resolve(".5_cover_abc-123.tmp.jpg"), new byte[]{2});
        Path oldAvatar = Files.write(avatar.resolve(".U123456789012_abc-123.tmp"), new byte[]{5});
        Path oldBackground = Files.write(background.resolve(".U123456789012_abc-123.tmp"), new byte[]{7});
        Path freshUpload = Files.write(messages.resolve(".upload_new.tmp"), new byte[]{3});
        Path formal = Files.write(moments.resolve("5.jpg"), new byte[]{4});
        Path formalAvatar = Files.write(avatar.resolve("U123456789012.jpg"), new byte[]{6});
        Path formalBackground = Files.write(background.resolve("U123456789012.jpg"), new byte[]{8});
        for (Path p : List.of(oldUpload, oldCover, oldAvatar, oldBackground, formal)) {
            assertThat(p.toFile().setLastModified(old)).isTrue();
        }

        task.cleanupStaleTempFiles();

        assertThat(oldUpload).doesNotExist();
        assertThat(oldCover).doesNotExist();
        assertThat(oldAvatar).doesNotExist();
        assertThat(oldBackground).doesNotExist();
        assertThat(freshUpload).exists();
        assertThat(formal).exists();
        assertThat(formalAvatar).exists();
        assertThat(formalBackground).exists();
    }

    @Test
    void deletesGroupFileOrphansAndStaleGroupUploadDirs() throws Exception {
        AppConfigProperties props = new AppConfigProperties();
        props.setFileFolder(tempDir.toString());
        ChatFileCleanupTask task = new ChatFileCleanupTask(chatFileMapper, props, groupFileService);
        Path groupFiles = Files.createDirectories(tempDir.resolve("group_files"));
        Path orphan = Files.write(groupFiles.resolve("12.mp4"), new byte[]{1});
        long old = System.currentTimeMillis() - 2 * 24 * 60 * 60 * 1000L;
        Path oldGroupTemp = Files.write(groupFiles.resolve(".upload_old.tmp"), new byte[]{2});
        assertThat(oldGroupTemp.toFile().setLastModified(old)).isTrue();
        Path oldDir = Files.createDirectories(tempDir.resolve("group_upload_temp/oldId"));
        Path oldPart = Files.write(oldDir.resolve("0.part"), new byte[]{3});
        assertThat(oldDir.toFile().setLastModified(old)).isTrue();
        Path freshDir = Files.createDirectories(tempDir.resolve("group_upload_temp/freshId"));
        Files.writeString(freshDir.resolve("0.part"), "x");
        when(chatFileMapper.selectOrphanIds(500)).thenReturn(List.of(12), List.of());
        when(chatFileMapper.deleteOrphanById(12)).thenReturn(1);

        task.cleanupOrphans();
        task.cleanupStaleTempFiles();

        assertThat(orphan).doesNotExist();
        assertThat(oldGroupTemp).doesNotExist();
        assertThat(oldDir).doesNotExist();
        assertThat(oldPart).doesNotExist();
        assertThat(freshDir).exists();
        verify(groupFileService).cleanupExpiredUploads(anyLong());
    }
}
