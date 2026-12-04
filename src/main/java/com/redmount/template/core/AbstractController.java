package com.redmount.template.core;

import com.github.pagehelper.PageInfo;
import com.redmount.template.configurer.PresentFieldCapturingFilter;
import com.redmount.template.core.exception.AuthorizationException;
import com.redmount.template.core.exception.ServiceException;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.SortedMap;

public abstract class AbstractController<T extends BaseDO> implements Controller<T> {

    /**
     * 未显式指定 size 时的默认每页条数
     */
    private static final int DEFAULT_PAGE_SIZE = 10;

    /**
     * 单页最大条数, 防止一次拉全表
     */
    private static final int MAX_PAGE_SIZE = 200;

    /**
     * 当前的运行模式
     */
    @Value("${spring.profiles.active}")
    private String env;

    protected ModelService service;

    /**
     * 新增或修改资源
     *
     * @param model 资源实体
     * @return 被影响的实体结果
     */
    @PutMapping
    @Override
    public Result<T> saveAutomatic(@RequestBody T model) {
        initService();
        markPresentFields(model);
        return ResultGenerator.genSuccessResult((T) service.saveAutomatically(model, true));
    }

    /**
     * 取资源列表
     * 4
     *
     * @param keywords     关键字
     * @param condition    条件(小驼峰形式,SQL子语句)
     * @param conditionRaw 原生SQL条件片段(传了它 condition 作废, 直接拼进 where)
     * @param relations    带的关系数据
     * @param orderBy      排序(仅支持主表字段排序)
     * @param page         取第几页
     * @param size         每页第几条
     * @return 带分页信息的实体列表
     */
    @GetMapping
    @Override
    public Result<PageInfo<T>> listAutomatic(@RequestParam(value = "keywords", defaultValue = "") String keywords,
                                             @RequestParam(value = "condition", defaultValue = "") String condition,
                                             @RequestParam(value = "conditionRaw", defaultValue = "") String conditionRaw,
                                             @RequestParam(value = "relations", defaultValue = "") String relations,
                                             @RequestParam(value = "orderBy", defaultValue = "updated desc") String orderBy,
                                             @RequestParam(value = "page", defaultValue = "1") int page,
                                             @RequestParam(value = "size", defaultValue = "10") int size) {
        initService();
        // 分页参数归一化: page 至少为 1, size 限定在 1~MAX_PAGE_SIZE.
        // 之前 size<=0 会走到 PageHelper 的 pageSizeZero, 变成"一次查全表", 大表上是明显的风险点.
        int safePage = Math.max(page, 1);
        int safeSize = size <= 0 ? DEFAULT_PAGE_SIZE : Math.min(size, MAX_PAGE_SIZE);
        PageInfo pageInfo = service.listAutomaticallyWithoutRelations(keywords, condition, conditionRaw, relations, orderBy, safePage, safeSize);
        if (StringUtils.isNotBlank(relations)) {
            pageInfo = service.listAutomaticallyWithRelations(pageInfo, relations);
        }
        return ResultGenerator.genSuccessResult(pageInfo);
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
        initService();
        T model = (T) service.getAutomatically(pk, relations);
        if (model == null) {
            throw new ServiceException(100017);
        }
        return ResultGenerator.genSuccessResult(model);
    }

    /**
     * 按pk删除
     *
     * @param pk 实体pk
     * @return 删除了多少条(1或0, 1代表删除成功, 0代表没有删除成功)
     */
    @DeleteMapping("/{pk}")
    @Override
    public Result<Integer> delAutomatic(@PathVariable String pk) {
        initService();
        return ResultGenerator.genSuccessResult(service.delAutomaticallyByPk(pk));
    }

    /**
     * 按条件物理删除
     *
     * @param condition    条件(小驼峰形式,SQL子语句)
     * @param conditionRaw 原生SQL条件片段(传了它 condition 作废)
     * @return 删除了多少条数据
     */
    @DeleteMapping
    @Override
    public Result<Integer> delByConditionAutomatic(@RequestParam(value = "condition", defaultValue = "") String condition,
                                                   @RequestParam(value = "conditionRaw", defaultValue = "") String conditionRaw) {
        if (StringUtils.isBlank(condition) && StringUtils.isBlank(conditionRaw)) {
            throw new ServiceException(100016);
        }
        initService();
        return ResultGenerator.genSuccessResult(service.delByConditionAutomatically(condition, conditionRaw));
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
        initService();
        markPresentFields(model);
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
        initService();
        markPresentFields(model);
        model.setPk(pk);
        return ResultGenerator.genSuccessResult((T) service.saveAutomatically(model, false));
    }

    @GetMapping("/count")
    @Override
    public Result<Integer> getCountByCondition(@RequestParam(value = "condition", defaultValue = "") String condition,
                                               @RequestParam(value = "conditionRaw", defaultValue = "") String conditionRaw) {
        initService();
        return ResultGenerator.genSuccessResult(service.getCountByCondition(condition, conditionRaw));
    }

    /**
     * 挂一个关系(定点操作)
     * 不需要回传整个关系列表, 只动传入的这一(批)目标
     *
     * @param pk       主实体pk
     * @param relation 关系字段名
     * @param payload  目标对象或数组
     * @return 受影响的条数
     */
    @PostMapping("/{pk}/{relation}")
    public Result<Integer> addRelation(@PathVariable String pk,
                                       @PathVariable String relation,
                                       @RequestBody(required = false) Object payload) {
        initService();
        return ResultGenerator.genSuccessResult(service.addRelation(pk, relation, payload));
    }

    /**
     * 解除一个关系(定点操作), 目标实体本身不删
     *
     * @param pk       主实体pk
     * @param relation 关系字段名
     * @param targetPk 目标实体pk
     * @return 受影响的条数
     */
    @DeleteMapping("/{pk}/{relation}/{targetPk}")
    public Result<Integer> removeRelation(@PathVariable String pk,
                                          @PathVariable String relation,
                                          @PathVariable String targetPk) {
        initService();
        return ResultGenerator.genSuccessResult(service.removeRelation(pk, relation, targetPk));
    }

    /**
     * 更新关系上的描述数据(如班级-教师关系上的课程), 只对多对多有效
     *
     * @param pk       主实体pk
     * @param relation 关系字段名
     * @param targetPk 目标实体pk
     * @param payload  关系描述数据
     * @return 受影响的条数
     */
    @PatchMapping("/{pk}/{relation}/{targetPk}")
    public Result<Integer> updateRelationData(@PathVariable String pk,
                                              @PathVariable String relation,
                                              @PathVariable String targetPk,
                                              @RequestBody Object payload) {
        initService();
        return ResultGenerator.genSuccessResult(service.updateRelationData(pk, relation, targetPk, payload));
    }

    private void initService() {
        if (service == null) {
            init();
        }
    }

    /**
     * 把"本次请求的 JSON 里出现过的字段"标到实体上.
     * <p>
     * 有了这份信息, 保存逻辑才能区分"字段没传"和"显式传了 null",
     * 从而保证 PUT 里漏传一个关系字段不会把关系清空。
     *
     * @param model 本次请求反序列化出来的实体
     */
    @SuppressWarnings("unchecked")
    private void markPresentFields(T model) {
        if (model == null) {
            return;
        }
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        if (attributes == null) {
            return;
        }
        Object present = attributes.getAttribute(PresentFieldCapturingFilter.PRESENT_FIELDS_ATTRIBUTE, RequestAttributes.SCOPE_REQUEST);
        if (present instanceof Set<?> names) {
            model.setPresentFields(new LinkedHashSet<>((Set<String>) names));
        }
    }

    /**
     * 取本实体的结构说明
     *
     * @return 实体结构说明
     */
    @GetMapping("/schema")
    public Result<SortedMap<String,Object>> getSchema() {
        if (!"dev".equalsIgnoreCase(env)) {
            // schema 会暴露完整表结构与关系定义, 非 dev 环境必须真的拒绝, 而不是只打一行日志
            throw new AuthorizationException("实体结构接口仅在 dev 环境开放");
        }
        initService();
        return ResultGenerator.genSuccessResult(service.getSchema());
    }
}
