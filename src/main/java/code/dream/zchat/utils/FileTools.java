package code.dream.zchat.utils;

import code.dream.zchat.entity.enums.FileTypeEnum;
import code.dream.zchat.exception.AppException;
import org.bytedeco.javacpp.Loader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.multipart.MultipartFile;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static code.dream.zchat.constants.Constants.*;

/**
 * 文件工具类
 */
public class FileTools {
    private static final Logger log = LoggerFactory.getLogger(FileTools.class);
    // 头像/群封面/朋友圈背景大小与尺寸上限
    private static final long AVATAR_MAX_SIZE = 5 * 1024 * 1024L;
    private static final int AVATAR_MAX_DIMENSION = 4096;
    private static final int IMAGE_MAX_DIMENSION = 8192;
    private static final Pattern FFMPEG_DURATION_PATTERN = Pattern.compile(
            "Duration:\\s*(\\d+):(\\d+):(\\d+(?:\\.\\d+)?)");

    private FileTools() {
    }

    /**
     * 临时文件与流式计算的 MD5
     */
    public record TempFile(String path, String hash) {
    }

    /**
     * 校验文件大小
     *
     * @param fileType 文件类型
     * @param size     文件大小
     */
    public static void validateFileSize(FileTypeEnum fileType, long size) {
        switch (fileType) {
            case IMAGE:
                if (size > IMAGE_MAX_SIZE) {
                    throw new AppException(String.format("图片不能大于%dMB", IMAGE_MAX_MB));
                }
                break;
            case VIDEO:
                if (size > VIDEO_MAX_SIZE) {
                    throw new AppException(String.format("视频不能大于%dMB", VIDEO_MAX_MB));
                }
                break;
            case FILE:
                if (size > FILE_MAX_SIZE) {
                    throw new AppException(String.format("文件不能大于%dMB", FILE_MAX_MB));
                }
        }
    }

    /**
     * 把上传文件写到目标目录下的临时文件，同时流式计算 MD5，避免上传流读取两遍
     */
    public static TempFile saveTempFile(MultipartFile file, String target) {
        ensureDir(target);
        String dest = target + "/.upload_" + java.util.UUID.randomUUID() + ".tmp";
        try (java.io.InputStream in = file.getInputStream();
             java.io.OutputStream out = new java.io.FileOutputStream(dest)) {
            MessageDigest digest = MessageDigest.getInstance("MD5");
            byte[] buffer = new byte[8192];
            int len;
            while ((len = in.read(buffer)) != -1) {
                digest.update(buffer, 0, len);
                out.write(buffer, 0, len);
            }
            return new TempFile(dest, HexFormat.of().formatHex(digest.digest()));
        } catch (IOException | NoSuchAlgorithmException e) {
            log.error("临时文件保存失败, path: {}", dest, e);
            new File(dest).delete();
            throw new AppException("文件保存失败");
        }
    }

    /**
     * 流式计算已落盘文件的 MD5
     */
    public static String hashFile(String path) {
        try (java.io.InputStream in = Files.newInputStream(java.nio.file.Path.of(path))) {
            MessageDigest digest = MessageDigest.getInstance("MD5");
            byte[] buffer = new byte[8192];
            int len;
            while ((len = in.read(buffer)) != -1) {
                digest.update(buffer, 0, len);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (IOException | NoSuchAlgorithmException e) {
            log.error("文件哈希计算失败, path: {}", path, e);
            throw new AppException("文件保存失败");
        }
    }

    /**
     * 将临时文件改名为最终文件（数据库主键确定后调用，同目录移动很快）
     */
    public static String targetPath(String target, Integer fileId, String originalFilename) {
        return target + "/" + fileId + safeExt(originalFilename);
    }

    public static String moveTempFile(String tempPath, Integer fileId, String target, String originalFilename) {
        String dest = targetPath(target, fileId, originalFilename);
        try {
            java.nio.file.Files.move(
                    java.nio.file.Path.of(tempPath),
                    java.nio.file.Path.of(dest),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            return dest;
        } catch (IOException e) {
            log.error("文件移动失败, path: {}", dest, e);
            throw new AppException("文件保存失败");
        }
    }

    private static File ensureDir(String target) {
        File dir = new File(target);
        if (!dir.exists() && !dir.mkdirs()) {
            log.error("目录创建失败, path: {}", target);
            throw new AppException("文件保存失败");
        }
        return dir;
    }

    // 后缀名（只保留字母数字，防止路径穿越）
    private static String safeExt(String filename) {
        if (filename == null) {
            return "";
        }
        int index = filename.lastIndexOf(".");
        if (index == -1) {
            return "";
        }
        String rawExt = filename.substring(index + 1);
        return rawExt.matches("[A-Za-z0-9]+") ? "." + rawExt : "";
    }

    /**
     * 清洗用户上传的文件名：去掉路径分隔符/控制字符，并按长度截断保留扩展名
     */
    public static String sanitizeFileName(String filename, int maxLen) {
        if (filename == null) {
            return null;
        }
        String name = filename.replaceAll("[\\\\/\\p{Cntrl}]", "_").trim();
        if (name.isEmpty()) {
            return "file";
        }
        // 与写盘使用的 safeExt 保持一致：非法或过长的后缀直接去掉，避免消息 URL 和磁盘文件名不同
        int dot = name.lastIndexOf('.');
        if (dot >= 0) {
            String rawExt = name.substring(dot + 1);
            if (!rawExt.matches("[A-Za-z0-9]+") || rawExt.length() > 10) {
                name = name.substring(0, dot).trim();
                // 剥掉一层非法后缀后可能仍以点结尾（如 report..、...），继续清掉，避免 URL 与磁盘后缀不一致
                name = name.replaceAll("\\.+$", "");
                if (name.isEmpty()) {
                    return "file";
                }
            }
        }
        if (name.length() <= maxLen) {
            return name;
        }
        dot = name.lastIndexOf('.');
        String ext = (dot >= 0 && name.length() - dot <= 10) ? name.substring(dot) : "";
        int keep = Math.max(1, maxLen - ext.length());
        return name.substring(0, keep) + ext;
    }

    /**
     * 校验头像/封面图片格式、大小和尺寸（不写盘），用于在数据库事务提交前先拒绝非法图片
     */
    public static void validateAvatar(MultipartFile avatar) {
        readAvatarImage(avatar);
    }

    /**
     * 仅读取图片头校验宽高，不解码像素，防止小文件超大分辨率图片
     */
    public static void validateImageDimensions(MultipartFile image) {
        validateImageDimensions(image, IMAGE_MAX_DIMENSION);
    }

    private static void validateImageDimensions(MultipartFile image, int maxDimension) {
        if (image == null || image.isEmpty()) {
            throw new AppException("图片不能为空");
        }
        try (javax.imageio.stream.ImageInputStream input = ImageIO.createImageInputStream(image.getInputStream())) {
            validateImageDimensions(input, maxDimension);
        } catch (AppException e) {
            throw e;
        } catch (IOException e) {
            throw new AppException("无法读取图片文件");
        }
    }

    /**
     * 群文件合并后按文件校验图片宽高
     */
    public static void validateImageDimensions(File image) {
        if (image == null || !image.isFile()) {
            throw new AppException("无法读取图片文件");
        }
        try (javax.imageio.stream.ImageInputStream input = ImageIO.createImageInputStream(image)) {
            validateImageDimensions(input, IMAGE_MAX_DIMENSION);
        } catch (AppException e) {
            throw e;
        } catch (IOException e) {
            throw new AppException("无法读取图片文件");
        }
    }

    private static void validateImageDimensions(javax.imageio.stream.ImageInputStream input, int maxDimension)
            throws IOException {
        if (input == null) {
            throw new AppException("无法读取图片文件");
        }
        java.util.Iterator<javax.imageio.ImageReader> readers = ImageIO.getImageReaders(input);
        // ImageIO 不支持 WebP，跳过尺寸校验以保留原有上传能力
        if (!readers.hasNext()) {
            return;
        }
        javax.imageio.ImageReader reader = readers.next();
        int width;
        int height;
        try {
            reader.setInput(input, true, true);
            width = reader.getWidth(0);
            height = reader.getHeight(0);
        } catch (RuntimeException e) {
            // 零帧 GIF 等畸形图片会让 reader 读取宽高时抛未检查异常
            throw new AppException("无法读取图片文件");
        } finally {
            reader.dispose();
        }
        if (width <= 0 || height <= 0 || width > maxDimension || height > maxDimension) {
            throw new AppException("图片尺寸不能超过" + maxDimension + "x" + maxDimension);
        }
    }

    // 读取并校验头像/封面图片，供校验和保存复用同一套限制
    private static BufferedImage readAvatarImage(MultipartFile avatar) {
        if (avatar == null || avatar.isEmpty()) {
            throw new AppException("图片不能为空");
        }
        if (avatar.getSize() > AVATAR_MAX_SIZE) {
            throw new AppException("图片不能大于5MB");
        }
        validateImageDimensions(avatar, AVATAR_MAX_DIMENSION);
        try (javax.imageio.stream.ImageInputStream input = ImageIO.createImageInputStream(avatar.getInputStream())) {
            if (input == null) {
                throw new AppException("无法读取图片文件");
            }
            java.util.Iterator<javax.imageio.ImageReader> readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) {
                throw new AppException("无法读取图片文件");
            }
            javax.imageio.ImageReader reader = readers.next();
            try {
                reader.setInput(input, true, true);
                BufferedImage image = reader.read(0);
                if (image == null) {
                    throw new AppException("无法读取图片文件");
                }
                return image;
            } finally {
                reader.dispose();
            }
        } catch (AppException e) {
            throw e;
        } catch (IOException e) {
            throw new AppException("无法读取图片文件");
        }
    }

    // 同目录临时文件 + 原子替换，避免写入中断破坏原文件
    private static void moveReplace(java.nio.file.Path source, java.nio.file.Path target) throws IOException {
        try {
            java.nio.file.Files.move(source, target,
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        } catch (java.nio.file.AtomicMoveNotSupportedException e) {
            java.nio.file.Files.move(source, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /**
     * 保存头像到本地
     *
     * @param avatar 用户头像/群聊封面
     * @param contactId 联系人id
     * @param target 目标目录
     */
    public static void saveAvatar(MultipartFile avatar, String contactId, String target) {
        BufferedImage image = readAvatarImage(avatar);
        File dir = ensureDir(target);
        File tempFile = new File(dir, "." + contactId + "_" + java.util.UUID.randomUUID() + ".tmp");
        File outputFile = new File(target, contactId + ".jpg");
        try {
            // 以jpg格式写入临时文件，成功后再替换，失败时保留原头像
            boolean result = ImageIO.write(image, "jpg", tempFile);
            if (!result) {
                log.error("头像格式转换失败, path: {}", outputFile.getAbsolutePath());
                throw new AppException("图片格式转换失败");
            }
            moveReplace(tempFile.toPath(), outputFile.toPath());
        } catch (IOException e) {
            log.error("更新头像失败", e);
            throw new AppException("更新头像失败");
        } finally {
            if (tempFile.exists() && !tempFile.delete()) {
                log.warn("头像临时文件清理失败, path: {}", tempFile.getAbsolutePath());
            }
        }
    }

    // 封面生成专用单线程池 + 有界队列：不占用 HTTP 请求线程，异常流量下也不无限堆积
    private static final java.util.concurrent.ExecutorService COVER_EXECUTOR =
            new java.util.concurrent.ThreadPoolExecutor(
                    1, 1, 0L, java.util.concurrent.TimeUnit.MILLISECONDS,
                    new java.util.concurrent.ArrayBlockingQueue<>(100),
                    r -> {
                        Thread t = new Thread(r, "video-cover");
                        t.setDaemon(true);
                        return t;
                    },
                    (r, executor) -> log.warn("视频封面任务队列已满，丢弃本次封面生成"));

    /**
     * 异步生成视频封面（由后台线程执行）
     */
    public static void generateCoverAsync(String savePath, Integer fileId, String target) {
        COVER_EXECUTOR.submit(() -> generateCover(savePath, fileId, target));
    }

    /**
     * 从 ffmpeg -i 的输出解析视频时长（秒），无法解析返回 -1
     */
    static double parseFfmpegDurationSeconds(String output) {
        if (output == null) {
            return -1;
        }
        Matcher matcher = FFMPEG_DURATION_PATTERN.matcher(output);
        if (!matcher.find()) {
            return -1;
        }
        try {
            return Integer.parseInt(matcher.group(1)) * 3600.0
                    + Integer.parseInt(matcher.group(2)) * 60.0
                    + Double.parseDouble(matcher.group(3));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /**
     * 构造 ffmpeg 子进程，Linux/macOS 需把 JavaCPP 缓存目录加入动态库搜索路径
     */
    private static ProcessBuilder ffmpegProcessBuilder(String ffmpeg, String... args) {
        List<String> command = new ArrayList<>();
        command.add(ffmpeg);
        command.addAll(Arrays.asList(args));
        ProcessBuilder builder = new ProcessBuilder(command);
        File dir = new File(ffmpeg).getAbsoluteFile().getParentFile();
        if (dir != null) {
            String os = System.getProperty("os.name", "");
            String key = os.contains("Windows") ? "PATH"
                    : (os.contains("Mac") ? "DYLD_LIBRARY_PATH" : "LD_LIBRARY_PATH");
            String current = builder.environment().get(key);
            builder.environment().put(key, current == null || current.isEmpty()
                    ? dir.getAbsolutePath()
                    : dir.getAbsolutePath() + File.pathSeparator + current);
        }
        return builder;
    }

    /**
     * 通过 ffmpeg 读取视频头信息并校验时长，避免上传超长视频
     */
    public static void validateVideoDuration(String savePath, int maxSeconds) {
        File outputFile = null;
        Process process = null;
        try {
            outputFile = File.createTempFile("zchat-video-duration-", ".log");
            String ffmpeg = Loader.load(org.bytedeco.ffmpeg.ffmpeg.class);
            ProcessBuilder builder = ffmpegProcessBuilder(ffmpeg, "-hide_banner", "-i", savePath);
            builder.redirectErrorStream(true);
            builder.redirectOutput(outputFile);
            process = builder.start();
            process.getOutputStream().close();
            if (!process.waitFor(10, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                process.waitFor(5, TimeUnit.SECONDS);
                throw new AppException("无法读取视频信息");
            }
            String output = new String(Files.readAllBytes(outputFile.toPath()), StandardCharsets.UTF_8);
            double seconds = parseFfmpegDurationSeconds(output);
            if (seconds < 0) {
                throw new AppException("无法读取视频信息");
            }
            if (seconds > maxSeconds) {
                throw new AppException("视频时长不能超过" + maxSeconds + "秒");
            }
        } catch (AppException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AppException("无法读取视频信息");
        } catch (IOException e) {
            throw new AppException("无法读取视频信息");
        } finally {
            if (process != null && process.isAlive()) {
                process.destroyForcibly();
            }
            if (outputFile != null && outputFile.exists() && !outputFile.delete()) {
                log.warn("视频时长临时文件清理失败, path: {}", outputFile.getAbsolutePath());
            }
        }
    }

    /**
     * 生成视频封面
     * @param savePath 视频文件保存路径
     * @param fileId 文件id
     * @param target 目标目录
     */
    public static void generateCover(String savePath, Integer fileId, String target) {
        String outputPath = target + "/" + fileId + "_cover.jpg";
        // ffmpeg 依据扩展名选择 muxer，临时文件仍需 .jpg 后缀
        File tempFile = new File(target, "." + fileId + "_cover_" + java.util.UUID.randomUUID() + ".tmp.jpg");
        File outputFile = new File(outputPath);
        boolean moved = false;
        try {
            // 确保父目录存在（目录已存在时 mkdirs 返回 false，不能当失败）
            File parent = outputFile.getParentFile();
            if (parent != null && !parent.exists() && !parent.mkdirs()) {
                log.error("视频封面目录创建失败, path: {}", target);
                throw new AppException("文件保存失败");
            }
            String ffmpeg = Loader.load(org.bytedeco.ffmpeg.ffmpeg.class);
            // -ss 0 取首帧，避免一秒内的短视频 seek 越界后生成不了封面
            ProcessBuilder extractBuilder = ffmpegProcessBuilder(ffmpeg, "-ss", "0", "-i", savePath,
                    "-frames:v", "1", "-y", "-loglevel", "error", tempFile.getAbsolutePath());
            extractBuilder.redirectErrorStream(true);
            extractBuilder.redirectOutput(ProcessBuilder.Redirect.DISCARD);
            Process process = extractBuilder.start();
            if (!process.waitFor(30, java.util.concurrent.TimeUnit.SECONDS)) {
                process.destroyForcibly();
                process.waitFor(5, java.util.concurrent.TimeUnit.SECONDS);
                log.error("视频封面生成超时，已终止进程, videoPath: {}", savePath);
                return;
            }
            int exitCode = process.exitValue();
            if (exitCode == 0 && tempFile.exists()) {
                moveReplace(tempFile.toPath(), outputFile.toPath());
                moved = true;
                log.info("视频封面生成成功: {}", outputPath);
            } else {
                log.error("视频封面生成失败, videoPath: {}, exitCode: {}, outputExists: {}",
                        savePath, exitCode, tempFile.exists());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.error("视频封面生成被中断, videoPath: {}", savePath, e);
        } catch (IOException e) {
            log.error("视频封面生成失败, videoPath: {}, error:", savePath, e);
        } finally {
            if (!moved && tempFile.exists() && !tempFile.delete()) {
                log.warn("视频封面临时文件清理失败, path: {}", tempFile.getAbsolutePath());
            }
        }
    }
}
