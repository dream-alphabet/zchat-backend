package code.dream.zchat.entity.req.moments;

import jakarta.validation.constraints.NotNull;
import lombok.Data;
import org.springframework.web.multipart.MultipartFile;

/**
 * 更新朋友圈背景请求
 */
@Data
public class UpdateBackgroundReq {

    @NotNull(message = "背景图片不能为空")
    private MultipartFile background;
}
