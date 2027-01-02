package code.dream.zchat.entity.enums;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

import static code.dream.zchat.constants.Constants.SUPPORTED_IMAGE_FORMATS;
import static code.dream.zchat.constants.Constants.SUPPORTED_VIDEO_FORMATS;

/**
 * 文件类型枚举
 */
@Getter
@RequiredArgsConstructor
public enum FileTypeEnum {
    IMAGE(0, "图片"),
    VIDEO(1, "视频"),
    FILE(2, "其他文件");

    private final Integer type;
    private final String desc;

    /**
     * 根据文件后缀获取文件类型
     * @param filename 文件名
     * @return FileTypeEnum
     */
    public static FileTypeEnum getByExt(String filename) {
        final int index = filename.lastIndexOf(".");
        // 没有后缀名，返回其他文件
        if (index == -1) {
            return FILE;
        }
        // 扩展名统一转小写，兼容 IMG_001.JPG 这类大写后缀
        final String ext = filename.substring(index + 1).toLowerCase();
        if (SUPPORTED_IMAGE_FORMATS.contains(ext)) {
            return IMAGE;
        } else if (SUPPORTED_VIDEO_FORMATS.contains(ext)) {
            return VIDEO;
        }
        return FILE;
    }

    public static FileTypeEnum fromType(Integer type) {
        for (FileTypeEnum value : values()) {
            if (value.type.equals(type)) {
                return value;
            }
        }
        return FILE;
    }
}
