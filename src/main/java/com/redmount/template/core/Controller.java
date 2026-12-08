package com.redmount.template.core;

import io.swagger.v3.oas.annotations.Operation;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.SortedMap;

public interface Controller<T> {
    /**
     * 说明: 所有返回实体的接口, 每个实体上都带一个 {@code _present} 数组,
     * 列出这次后端实际装载了哪些属性(列)。带出关系实体时, 关系实体自己也带一份。
     * 前端据此区分"查出来是 null"和"压根没查", 回写(PATCH)时不会把"没查"当成"要清空"。
     */
    /**
     * 新增或修改资源
     *
     * @param model 资源实体
     * @return 被影响的实体结果
     */
    @Operation(summary = "新增或修改资源")
    Result<T> saveAutomatic(T model);

    /**
     * 强制增加实体
     *
     * @param model 资源实体
     * @return 增加的实体
     */
    @Operation(summary = "强制添加资源")
    Result<T> addAutomatic(T model);

    /**
     * 强制修改实体
     *
     * @param model 待修改的资源实体
     * @return 修改后的资源实体
     * @param pk 待更新的实体pk
     */
    @Operation(summary = "局部更新资源")
    Result<T> modifyAutomatic(String pk, T model);

    /**
     * 取资源列表
     *
     * @param keywords  关键字
     * @param condition 条件(小驼峰形式,SQL子语句; 支持关联路径, 如 adviser.name like '%李%')
     * @param relations 带的关系数据(支持多层, 父级可省略: teachers.clazzes.adviser,students)
     * @param orderBy   排序(仅支持主表字段排序)
     * @param page      取第几页
     * @param size      每页第几条
     * @return 带分页信息的实体列表
     */
    @Operation(summary = "取资源列表(带分页信息)")
    Result<PageResult<T>> listAutomatic(String keywords, String condition, String relations, String orderBy, int page, int size);

    /**
     * 按pk取实体
     *
     * @param pk        实体pk
     * @param relations 带的关系数据(支持多层, 父级可省略: teachers.clazzes.adviser,students)
     * @return 带关系数据的单一实体
     */
    @Operation(summary = "按pk取单个资源")
    Result<T> getAutomatic(String pk, String relations);

    /**
     * 按pk物理删除
     *
     * @param pk 实体pk
     * @return 删除了多少条(1或0, 1代表删除成功, 0代表没有删除成功)
     */
    @Operation(summary = "按pk物理删除资源")
    Result<Integer> delAutomatic(String pk);

    /**
     * 按条件物理删除
     *
     * @param condition 条件(小驼峰形式,SQL Where子语句)
     * @return 删除了多少条数据
     */
    @Operation(summary = "按条件物理删除资源")
    Result<Integer> delByConditionAutomatic(String condition);

    /**
     * 按条件取数量
     * @param condition 条件(小驼峰形式,SQL Where子语句; 支持关联路径; 不传则统计全部)
     * @return 数量放在 {@code Result.count} 字段里, 不再占用 {@code data}
     */
    @Operation(summary = "按条件取数量")
    Result<Integer> getCountByCondition(@RequestParam(value = "condition", defaultValue = "") String condition);
    /**
     * 取实体说明
     *
     * @return 带注释的实体说明
     */
    @Operation(summary = "取资源的全部可见结构")
    Result<SortedMap> getSchema();

    /**
     * 初始化(目前主要用于初始化service,使之不为空)
     */
    void init();
}