package code.dream.zchat.utils;

import code.dream.zchat.entity.enums.FileTypeEnum;
import code.dream.zchat.exception.AppException;
import org.bytedeco.javacpp.Loader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.util.DigestUtils;
import org.springframework.web.multipart.MultipartFile;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;

import static code.dream.zchat.entity.constants.Constants.*;

/**
 * 文件工具类
 */
public class FileTools {
    private static final Logger log = LoggerFactory.getLogger(FileTools.class);

    private FileTools() {
    }

    /**
     * 计算文件哈希
     *
     * @param file 文件
     * @return 文件哈希
     */
    public static String getFileHash(MultipartFile file) {
        try {
            return DigestUtils.md5DigestAsHex(file.getInputStream());
        } catch (IOException e) {
            log.error("计算文件哈希失败, file: {}", file.getOriginalFilename(), e);
            throw new AppException("文件保存失败");
        }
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
            case FILE:
                if (size > FILE_MAX_SIZE) {
                    throw new AppException(String.format("文件不能大于%dMB", FILE_MAX_MB));
                }
        }
    }

    /**
     * 将文件(头像/消息文件)保存到指定目录
     * @param file 文件
     * @param fileId 文件id/用户id/群id
     * @param target 目标目录
     * @return 文件保存路径
     */
    public static String saveFile(MultipartFile file, Integer fileId, String target) {
        // 原始文件名
        String filename = file.getOriginalFilename();
        if (filename == null) {
            throw new AppException("文件名为空");
        }
        // 判断目录是否存在，不存在就创建
        File dir = new File(target);
        if (!dir.exists()) {
            boolean flag = dir.mkdirs();
            if (!flag) {
                log.error("目录创建失败, path: {}", target);
                throw new AppException("文件保存失败");
            }
        }
        int index = filename.lastIndexOf(".");
        // 后缀名
        String ext = "";
        if (index != -1) {
            ext = filename.substring(index);
        }
        // 目标文件路径
        String dest = target + "/" + fileId + ext;
        try {
            file.transferTo(new File(dest));
            log.info("文件保存成功: {}", dest);
            return dest;
        } catch (IOException e) {
            log.error("文件保存失败, path: {}", dest, e);
            throw new AppException("文件保存失败");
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
        // 校验头像大小
        validateFileSize(FileTypeEnum.IMAGE, avatar.getSize());
        try {
            // 从MultipartFile获取输入流并读取为 BufferedImage
            BufferedImage image = ImageIO.read(avatar.getInputStream());
            // 检查图片是否读取成功
            if (image == null) {
                throw new AppException("无法读取图片文件");
            }
            // 判断目录是否存在，不存在就创建
            File dir = new File(target);
            if (!dir.exists()) {
                boolean flag = dir.mkdirs();
                if (!flag) {
                    log.error("头像目录创建失败, path: {}", target);
                    throw new AppException("文件保存失败");
                }
            }
            // 输出文件
            File outputFile = new File(target, contactId + ".jpg");
            // 以jpg格式写入
            boolean result = ImageIO.write(image, "jpg", outputFile);
            if (!result) {
                log.error("头像格式转换失败, path: {}", outputFile.getAbsolutePath());
                throw new AppException("图片格式转换失败");
            }
        } catch (IOException e) {
            log.error("更新头像失败", e);
            throw new AppException("更新头像失败");
        }
    }

    /**
     * 生成视频封面
     * @param savePath 视频文件保存路径
     * @param fileId 文件id
     * @param target 目标目录
     */
    public static void generateCover(String savePath, Integer fileId, String target) {
        try {
            String outputPath = target + "/" + fileId + "_cover.jpg";
            // 封面输出文件
            File outputFile = new File(outputPath);
            // 确保父目录存在
            boolean flag = outputFile.getParentFile().mkdirs();
            if (!flag) {
                log.error("视频封面目录创建失败, path: {}", target);
                throw new AppException("文件保存失败");
            }
            String ffmpeg = Loader.load(org.bytedeco.ffmpeg.ffmpeg.class);
            ProcessBuilder extractBuilder = new ProcessBuilder(ffmpeg, "-i", savePath, "-f", "image2", "-ss", "1", "-frames:v", "1", "-y", outputPath);
            extractBuilder.inheritIO().start().waitFor();
            log.info("视频封面生成成功: {}", outputPath);
        } catch (InterruptedException | IOException e) {
            log.error("视频封面生成失败, videoPath: {}, error:", savePath, e);
        }
    }
}
