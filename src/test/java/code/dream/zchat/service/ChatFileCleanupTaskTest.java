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
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ChatFileCleanupTaskTest {

    @Mock
    ChatFileMapper chatFileMapper;

    @TempDir
    Path tempDir;

    // 没有孤儿时直接结束，不列目录、不删除任何文件
    @Test
    void noOrphansDoesNotScanOrDelete() throws Exception {
        AppConfigProperties props = new AppConfigProperties();
        props.setFileFolder(tempDir.toString());
        ChatFileCleanupTask task = new ChatFileCleanupTask(chatFileMapper, props);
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
        ChatFileCleanupTask task = new ChatFileCleanupTask(chatFileMapper, props);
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
        ChatFileCleanupTask task = new ChatFileCleanupTask(chatFileMapper, props);
        Path messages = Files.createDirectories(tempDir.resolve("messages"));
        Path file = Files.write(messages.resolve("8.txt"), new byte[]{1});
        when(chatFileMapper.selectOrphanIds(500)).thenReturn(List.of(8));
        when(chatFileMapper.deleteOrphanById(8)).thenReturn(0);

        task.cleanupOrphans();

        assertThat(file).exists();
    }
}
