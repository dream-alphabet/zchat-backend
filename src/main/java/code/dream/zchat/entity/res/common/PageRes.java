package code.dream.zchat.entity.res.common;

import com.baomidou.mybatisplus.core.metadata.IPage;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;

/**
 * 分页响应结果
 */
@Data
@Schema(description = "分页响应结果")
public class PageRes<T> {
    @Schema(description = "总页数")
    private long pages;
    @Schema(description = "总条数")
    private long total;
    @Schema(description = "是否还有下一页（时间线分页用它替代精确计数）")
    private Boolean hasMore;
    @Schema(description = "数据列表")
    private List<T> list;

    public static <R> PageRes<R> fromPage(IPage<R> page) {
        PageRes<R> res = new PageRes<>();
        res.setPages(page.getPages());
        res.setTotal(page.getTotal());
        res.setList(page.getRecords());
        return res;
    }
}
