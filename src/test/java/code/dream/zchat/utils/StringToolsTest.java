package code.dream.zchat.utils;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class StringToolsTest {

    // 按 code point 截断：1500 个 emoji 不超过 2000 不应被截成 1000 个
    @Test
    void substringByCodePointsKeepsEmojiCount() {
        String emojis = "😀".repeat(1500);
        assertThat(StringTools.substringByCodePoints(emojis, 2000)).isEqualTo(emojis);
        String truncated = StringTools.substringByCodePoints(emojis, 1000);
        assertThat(truncated.codePointCount(0, truncated.length())).isEqualTo(1000);
        assertThat(StringTools.substringByCodePoints("abc", 2)).isEqualTo("ab");
        assertThat(StringTools.substringByCodePoints(null, 2)).isNull();
    }
}
