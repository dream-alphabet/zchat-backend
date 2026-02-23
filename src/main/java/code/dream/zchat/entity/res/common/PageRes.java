package code.dream.zchat.entity.res.common;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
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
    @Schema(description = "数据列表")
    private List<T> list;

    public static <R> PageRes<R> getPageResult(Page<R> result) {
        PageRes<R> pageRes = new PageRes<>();
        pageRes.setPages(result.getPages());
        pageRes.setTotal(result.getTotal());
        pageRes.setList(result.getRecords());
        return pageRes;
    }
}
