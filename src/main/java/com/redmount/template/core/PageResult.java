package com.redmount.template.core;

import com.mybatisflex.core.paginate.Page;
import lombok.Data;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * 分页结果封装。
 * <p>
 * 替代原先的 PageHelper 的 {@code PageInfo}，字段名尽量保持一致，
 * 前端只需要关心 pageNum / pageSize / total / pages / list 即可。
 *
 * @author 朱峰
 */
@Data
public class PageResult<T> implements Serializable {

    private static final long serialVersionUID = 1L;

    /**
     * 当前页码，从 1 开始
     */
    private long pageNum;

    /**
     * 每页条数
     */
    private long pageSize;

    /**
     * 总条数
     */
    private long total;

    /**
     * 总页数
     */
    private long pages;

    /**
     * 当前页数据
     */
    private List<T> list = new ArrayList<>();

    /**
     * 是否还有下一页
     */
    private boolean hasNextPage;

    public static <T> PageResult<T> of(Page<T> page) {
        PageResult<T> result = new PageResult<>();
        result.setPageNum(page.getPageNumber());
        result.setPageSize(page.getPageSize());
        result.setTotal(page.getTotalRow());
        result.setPages(page.getTotalPage());
        result.setHasNextPage(page.hasNext());
        result.setList(page.getRecords() == null ? new ArrayList<>() : page.getRecords());
        return result;
    }

    /**
     * 转换当前页的数据类型，分页信息保持不变
     *
     * @param converter 转换函数
     * @return 新的分页结果
     */
    public <R> PageResult<R> map(Function<? super T, ? extends R> converter) {
        PageResult<R> result = new PageResult<>();
        result.setPageNum(pageNum);
        result.setPageSize(pageSize);
        result.setTotal(total);
        result.setPages(pages);
        result.setHasNextPage(hasNextPage);
        List<R> converted = new ArrayList<>(list.size());
        for (T item : list) {
            converted.add(converter.apply(item));
        }
        result.setList(converted);
        return result;
    }
}