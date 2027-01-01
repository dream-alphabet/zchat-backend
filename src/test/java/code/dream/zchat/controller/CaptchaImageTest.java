package code.dream.zchat.controller;

import com.wf.captcha.SpecCaptcha;
import com.wf.captcha.base.Captcha;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CaptchaImageTest {

    @Test
    void numericCaptchaDoesNotNeedScriptEngine() {
        System.setProperty("java.awt.headless", "true");
        SpecCaptcha captcha = new SpecCaptcha(100, 48, 4);
        captcha.setCharType(Captcha.TYPE_ONLY_NUMBER);

        String text = captcha.text();
        assertNotNull(text);
        assertTrue(text.matches("\\d{4}"), "验证码应为 4 位数字: " + text);

        String image = captcha.toBase64();
        assertNotNull(image);
        assertFalse(image.isEmpty());
    }
}
