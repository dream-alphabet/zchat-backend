package code.dream.zchat.utils;

import code.dream.zchat.exception.AppException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileToolsTest {

    @TempDir
    Path tempDir;

    private byte[] png(int width, int height) throws Exception {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }

    // 空文件/未传图片给出业务提示而不是 NPE
    @Test
    void nullAvatarRejected() {
        assertThatThrownBy(() -> FileTools.saveAvatar(null, "U1", tempDir.toString()))
                .isInstanceOf(AppException.class)
                .hasMessage("图片不能为空");
    }

    // 超过 5MB 的头像直接拒绝
    @Test
    void avatarOver5MbRejected() {
        byte[] bytes = new byte[5 * 1024 * 1024 + 1];
        MockMultipartFile file = new MockMultipartFile("avatar", "a.png", "image/png", bytes);

        assertThatThrownBy(() -> FileTools.saveAvatar(file, "U1", tempDir.toString()))
                .isInstanceOf(AppException.class)
                .hasMessage("图片不能大于5MB");
    }

    // 小文件但分辨率超限（图片炸弹）在解码前就被拒绝
    @Test
    void avatarTooWideRejected() throws Exception {
        byte[] bytes = png(4097, 1);
        MockMultipartFile file = new MockMultipartFile("avatar", "a.png", "image/png", bytes);

        assertThatThrownBy(() -> FileTools.saveAvatar(file, "U1", tempDir.toString()))
                .isInstanceOf(AppException.class)
                .hasMessageContaining("图片尺寸");
        assertThat(Files.exists(tempDir.resolve("U1.jpg"))).isFalse();
    }

    // 正常小图保存为 jpg
    @Test
    void smallAvatarSaved() throws Exception {
        MockMultipartFile file = new MockMultipartFile("avatar", "a.png", "image/png", png(16, 16));

        FileTools.saveAvatar(file, "U1", tempDir.toString());

        assertThat(Files.exists(tempDir.resolve("U1.jpg"))).isTrue();
        try (var files = Files.list(tempDir)) {
            assertThat(files.map(p -> p.getFileName().toString()).filter(n -> n.endsWith(".tmp"))).isEmpty();
        }
    }

    // 新头像替换旧头像，不残留临时文件
    @Test
    void avatarReplacesExistingAndCleansTemp() throws Exception {
        Path existing = tempDir.resolve("U1.jpg");
        Files.write(existing, "old-avatar".getBytes());
        MockMultipartFile file = new MockMultipartFile("avatar", "a.png", "image/png", png(16, 16));

        FileTools.saveAvatar(file, "U1", tempDir.toString());

        assertThat(Files.readAllBytes(existing)).isNotEqualTo("old-avatar".getBytes());
        try (var files = Files.list(tempDir)) {
            assertThat(files.map(p -> p.getFileName().toString()).filter(n -> n.endsWith(".tmp"))).isEmpty();
        }
    }

    // 非法图片拒绝保存，原头像保持不变
    @Test
    void invalidAvatarKeepsExistingFile() throws Exception {
        Path existing = tempDir.resolve("U1.jpg");
        Files.write(existing, "old-avatar".getBytes());
        MockMultipartFile file = new MockMultipartFile("avatar", "a.png", "image/png", new byte[]{1, 2, 3});

        assertThatThrownBy(() -> FileTools.saveAvatar(file, "U1", tempDir.toString()))
                .isInstanceOf(AppException.class);
        assertThat(Files.readString(existing)).isEqualTo("old-avatar");
    }

    // 封面生成失败时保留旧封面且不残留临时文件
    @Test
    void coverFailureKeepsExistingCover() throws Exception {
        Path existing = tempDir.resolve("7_cover.jpg");
        Files.write(existing, "old-cover".getBytes());

        FileTools.generateCover(tempDir.resolve("missing.mp4").toString(), 7, tempDir.toString());

        assertThat(Files.readString(existing)).isEqualTo("old-cover");
        try (var files = Files.list(tempDir)) {
            assertThat(files.map(p -> p.getFileName().toString()).filter(n -> n.endsWith(".tmp.jpg"))).isEmpty();
        }
    }

    // 特殊后缀要同时从消息文件名和磁盘路径里去掉，否则客户端按后缀拼 URL 会 404
    @Test
    void sanitizeFileNameMatchesStoredExtension() {
        assertThat(FileTools.sanitizeFileName("file.a-b", 200)).isEqualTo("file");
        assertThat(FileTools.sanitizeFileName("report.文档", 200)).isEqualTo("report");
        assertThat(FileTools.sanitizeFileName("a." + "b".repeat(11), 200)).isEqualTo("a");
        assertThat(FileTools.sanitizeFileName("report..", 200)).isEqualTo("report");
        assertThat(FileTools.sanitizeFileName("...", 200)).isEqualTo("file");
        assertThat(FileTools.sanitizeFileName("report..txt..", 200)).isEqualTo("report..txt");
        assertThat(FileTools.targetPath("/tmp", 7, "report..")).isEqualTo("/tmp/7");
        assertThat(FileTools.targetPath("/tmp", 7, FileTools.sanitizeFileName("file.a-b", 200)))
                .isEqualTo("/tmp/7");
        assertThat(FileTools.targetPath("/tmp", 7, FileTools.sanitizeFileName("photo.JPG", 200)))
                .isEqualTo("/tmp/7.JPG");
        String longName = FileTools.sanitizeFileName("a".repeat(300) + ".txt", 200);
        assertThat(longName).hasSize(200).endsWith(".txt");
        assertThat(FileTools.targetPath("/tmp", 7, longName)).isEqualTo("/tmp/7.txt");
    }

    @Test
    void parsesFfmpegDurationIncludingHoursAndFraction() {
        assertThat(FileTools.parseFfmpegDurationSeconds(
                "Duration: 01:02:03.50, start: 0.000000, bitrate: 100 kb/s")).isEqualTo(3723.5);
        assertThat(FileTools.parseFfmpegDurationSeconds(
                "  Duration: 00:01:00.00, start: 0.000000")).isEqualTo(60.0);
        assertThat(FileTools.parseFfmpegDurationSeconds(
                "Duration: 00:00:59.99, start: 0.000000")).isEqualTo(59.99);
    }

    @Test
    void returnsMinusOneWhenDurationIsMissingOrUnreadable() {
        assertThat(FileTools.parseFfmpegDurationSeconds("Duration: N/A, start: 0.000000")).isEqualTo(-1);
        assertThat(FileTools.parseFfmpegDurationSeconds("not a media file")).isEqualTo(-1);
        assertThat(FileTools.parseFfmpegDurationSeconds(null)).isEqualTo(-1);
    }
}
