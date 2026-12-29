package code.dream.zchat.entity.req.moments;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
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

    @Min(value = 0, message = "可见类型不合法")
    @Max(value = 3, message = "可见类型不合法")
    @Schema(description = "可见类型: 0-公开, 1-私密, 2-部分可见, 3-不给谁看", defaultValue = "0")
    private Integer visibleType = 0;

    @Size(max = 20000, message = "可见用户列表过长")
    @Schema(description = "visible_type=2或3时，可见/不可见的用户ID列表(JSON数组字符串)", requiredMode = Schema.RequiredMode.NOT_REQUIRED)
    private String visibleUsers;

    @AssertTrue(message = "visible_type=2或3时，必须指定合法的visible_users JSON数组")
    public boolean isValidVisibleUsers() {
        if (visibleType == null) return true;
        if (visibleType == 2 || visibleType == 3) {
            if (visibleUsers == null || visibleUsers.isBlank() || visibleUsers.length() > 20000) {
                return false;
            }
            try {
                cn.hutool.json.JSONArray arr = cn.hutool.json.JSONUtil.parseArray(visibleUsers);
                for (Object item : arr) {
                    if (!(item instanceof String)) {
                        return false;
                    }
                }
                // 限制数量，避免超大 IN 查询和超大 JSON 字段
                return !arr.isEmpty() && arr.size() <= 1000;
            } catch (Exception e) {
                return false;
            }
        }
        return true;
    }
}
