package code.dream.zchat.entity.enums;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class FileTypeEnumTest {

    // 大写扩展名也应识别为图片/视频
    @Test
    void uppercaseExtRecognized() {
        assertThat(FileTypeEnum.getByExt("IMG_0001.JPG")).isEqualTo(FileTypeEnum.IMAGE);
        assertThat(FileTypeEnum.getByExt("clip.MP4")).isEqualTo(FileTypeEnum.VIDEO);
        assertThat(FileTypeEnum.getByExt("doc.PDF")).isEqualTo(FileTypeEnum.FILE);
        assertThat(FileTypeEnum.getByExt("noext")).isEqualTo(FileTypeEnum.FILE);
    }
}
