package code.dream.zchat.controller;

import code.dream.zchat.config.AppConfig;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Slf4j
@RestController
@RequestMapping("/test")
@RequiredArgsConstructor
public class TestController {
    private final AppConfig appConfig;

    @GetMapping("/hello")
    public String hello() {
        System.out.println("ws端口: " + appConfig.getWsPort());
        System.out.println("文件存储目录: " + appConfig.getFileFolder());
        return "hello";
    }
}
