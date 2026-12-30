package code.dream.zchat.utils;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class StringToolsTest {

    @Test
    void substringByCharsKeepsNormalText() {
        assertThat(StringTools.substringByChars("abc", 2)).isEqualTo("ab");
        assertThat(StringTools.substringByChars("abc", 3)).isEqualTo("abc");
        assertThat(StringTools.substringByChars("abc", 10)).isEqualTo("abc");
        assertThat(StringTools.substringByChars(null, 2)).isNull();
    }

    // 截断边界正好落在 emoji 的高位代理上时，回退一位，避免产生孤立代理导致 utf8mb4 写入失败
    @Test
    void substringByCharsDoesNotSplitSurrogatePair() {
        // "a" + emoji = length 3，截断到 2 时不能把 emoji 切一半
        assertThat(StringTools.substringByChars("a😀", 2)).isEqualTo("a");
        assertThat(StringTools.substringByChars("a😀", 3)).isEqualTo("a😀");
        // 首字符就是高位代理时最大长度 1 应返回空串
        assertThat(StringTools.substringByChars("😀", 1)).isEmpty();
        assertThat(StringTools.substringByChars("😀", 2)).isEqualTo("😀");
    }
}
