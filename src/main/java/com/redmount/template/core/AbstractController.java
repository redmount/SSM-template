package com.redmount.template.core;


import com.redmount.template.core.exception.ServiceException;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.*;

import java.util.SortedMap;

public abstract class AbstractController<T extends BaseDO> implements Controller<T> {

    /**
     * 当前的运行模式
     */
    @Value("${spring.profiles.active}")
    private String env;

    /**
     * 本控制器对应的业务服务
     * <p>
     * 按泛型自动装配: 子类声明 {@code AbstractController<ClazzModel>}, Spring 就会去找
     * {@code ModelService<ClazzModel>} 的实现, 所以子类既不用声明
     * {@code @Autowired XxxService service}, 也不用在任何地方手工赋值.
     */
    @Autowired
    protected ModelService<T> service;

    /**
     * 新增或修改资源
     *
     * @param model 资源实体
     * @return 被影响的实体结果
     */
    @PutMapping
    @Override
    public Result<T> saveAutomatic(@RequestBody T model) {
        return ResultGenerator.genSuccessResult((T) service.saveAutomatically(model, true));
    }

    /**
     * 取资源列表
     * 4
     *
     * @param keywords  关键字
     * @param condition 条件(小驼峰形式,SQL子语句)
     * @param relations 带的关系数据(支持多层, 父级可省略: teachers.clazzes.adviser,students)
     * @param orderBy   排序(仅支持主表字段排序)
     * @param page      取第几页
     * @param size      每页第几条
     * @return 带分页信息的实体列表
     */
    @GetMapping
    @Override
    public Result<PageResult<T>> listAutomatic(@RequestParam(value = "keywords", defaultValue = "") String keywords,
                                             @RequestParam(value = "condition", defaultValue = "") String condition,
                                             @RequestParam(value = "relations", defaultValue = "") String relations,
                                             @RequestParam(value = "orderBy", defaultValue = "updated desc") String orderBy,
                                             @RequestParam(value = "page", defaultValue = "1") int page,
                                             @RequestParam(value = "size", defaultValue = "10") int size) {
        PageResult<T> pageResult = service.listAutomaticallyWithoutRelations(keywords, condition, orderBy, page, size);
        if (StringUtils.isNotBlank(relations)) {
            pageResult = service.listAutomaticallyWithRelations(pageResult, relations);
        }
        return ResultGenerator.genSuccessResult(pageResult);
    }

    /**
     * 按pk取实体
     *
     * @param pk        实体pk
     * @param relations 带的关系数据
     * @return 带关系数据的单一实体
     */
    @GetMapping("/{pk}")
    @Override
    public Result<T> getAutomatic(@PathVariable String pk, @RequestParam(defaultValue = "") String relations) {
        return ResultGenerator.genSuccessResult((T) service.getAutomatically(pk, relations));
    }

    /**
     * 按 pk 删除
     * <p>
     * 主表走逻辑删除({@code deleted = 1}); 只有多对多中间表的关系行是物理删除,
     * 因为中间表没有 {@code deleted} 列可以兜底。
     *
     * @param pk 实体pk
     * @return 受影响的主表行数(1 或 0)
     */
    @DeleteMapping("/{pk}")
    @Override
    public Result<Integer> delAutomatic(@PathVariable String pk) {
        return ResultGenerator.genSuccessResult(service.delAutomaticallyByPk(pk));
    }

    /**
     * 按条件删除(逻辑删除: 命中行只打 {@code deleted = 1} 标记, 数据仍在表里)
     * <p>
     * 顺带把命中行在多对多中间表里的关系行物理清理掉。条件为空直接拒绝(500006),
     * 不支持"无条件清空整表"。
     *
     * @param condition 条件(小驼峰形式,SQL子语句)
     * @return 受影响的主表行数
     */
    @DeleteMapping
    @Override
    public Result<Integer> delByConditionAutomatic(@RequestParam("condition") String condition) {
        if (StringUtils.isBlank(condition)) {
            throw new ServiceException(500006,
                    "条件删除必须提供 condition, 不接受无条件删除");
        }
        return ResultGenerator.genSuccessResult(service.delByConditionAutomatically(condition));
    }

    /**
     * 强制增加实体
     *
     * @param model 资源实体
     * @return 增加的实体
     */
    @PostMapping
    @Override
    public Result<T> addAutomatic(@RequestBody T model) {
        model.setPk(null);
        return ResultGenerator.genSuccessResult((T) service.saveAutomatically(model, false));
    }

    /**
     * 增量修改实体
     *
     * @param model 待修改的资源实体
     * @return 修改后的资源实体
     */
    @PatchMapping("/{pk}")
    @Override
    public Result<T> modifyAutomatic(@PathVariable("pk") String pk, @RequestBody T model) {
        model.setPk(pk);
        return ResultGenerator.genSuccessResult((T) service.saveAutomatically(model, false));
    }

    @GetMapping("/count")
    @Override
    @SuppressWarnings("unchecked")
    public Result<Integer> getCountByCondition(@RequestParam(value = "condition", defaultValue = "") String condition) {
        // 数量放在 count 字段里, data 不再复用(它的类型在各接口间不固定)
        return ResultGenerator.genSuccessResult().setCount(service.getCountByCondition(condition));
    }

    /**
     * 取本实体的结构说明
     *
     * @return 实体结构说明
     */
    @GetMapping("/schema")
    public Result<SortedMap> getSchema() {
        if (!"dev".equalsIgnoreCase(env)) {
            try {
                throw new Exception("禁止访问");
            } catch (Exception e) {
                e.printStackTrace();
            }
        }
        return ResultGenerator.genSuccessResult(service.getSchema());
    }
}
