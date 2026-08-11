package code.dream.zchat.entity.req.moments;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Size;
import lombok.Data;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

/**
 * 发布朋友圈动态请求
 */
@Data
@Schema(description = "发布朋友圈动态请求")
public class PublishMomentsReq {
    @Size(max = 1000, message = "文字内容不能超过1000字")
    @Schema(description = "文字内容", requiredMode = Schema.RequiredMode.NOT_REQUIRED)
    private String content;

    @Size(max = 9, message = "最多上传9个文件")
    @Schema(description = "图片/视频文件列表", requiredMode = Schema.RequiredMode.NOT_REQUIRED)
    private List<MultipartFile> files;

    @Max(value = 3, message = "可见类型不合法")
    @Schema(description = "可见类型: 0-公开, 1-私密, 2-部分可见, 3-不给谁看", defaultValue = "0")
    private Integer visibleType = 0;

    @Schema(description = "visible_type=2或3时，可见/不可见的用户ID列表(JSON数组字符串)", requiredMode = Schema.RequiredMode.NOT_REQUIRED)
    private String visibleUsers;

    @AssertTrue(message = "visible_type=2或3时，必须指定visible_users")
    public boolean isValidVisibleUsers() {
        if (visibleType == null) return true;
        if (visibleType == 2 || visibleType == 3) {
            return visibleUsers != null && !visibleUsers.isBlank();
        }
        return true;
    }
}
