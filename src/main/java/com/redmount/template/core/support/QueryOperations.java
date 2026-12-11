package com.redmount.template.core.support;

import com.mybatisflex.core.paginate.Page;
import com.mybatisflex.core.query.QueryWrapper;
import com.redmount.template.core.Mapper;
import com.redmount.template.core.PageResult;
import com.redmount.template.core.ProjectConstant;
import com.redmount.template.core.RelationConditionResolver;
import com.redmount.template.core.RelationSpec;
import com.redmount.template.core.exception.ServiceException;
import com.redmount.template.util.ReflectUtil;
import com.mybatisflex.annotation.Column;
import org.apache.commons.lang3.StringUtils;
import org.apache.ibatis.exceptions.TooManyResultsException;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 查询能力: 单个取、分页列、按条件找、计数, 以及排序参数的解析与校验.
 *
 * <h2>它负责什么</h2>
 * <ul>
 *     <li><b>读接口</b>: {@link #getAutomatically}、{@link #listAutomaticallyWithoutRelations}、
 *         {@code find*} 系列、{@code getCountByCondition} 两个重载</li>
 *     <li><b>排序</b>: {@link #applyOrderBy} 把前端传来的 {@code "name asc, created desc"} 解析成
 *         真实列名; 关系字段写成 {@code adviser.name} 时改写成标量子查询</li>
 * </ul>
 *
 * <h2>使用样例</h2>
 * <pre>{@code
 * // GET /clazz?keywords=一中&orderBy=name asc&page=1&size=20
 * PageResult<ClazzModel> page = service.listAutomaticallyWithoutRelations(
 *         "一中", "name like '%一中%'", "adviser.name desc", 1, 20);
 *
 * // GET /clazz/c01?relations=adviser,students
 * ClazzModel one = service.getAutomatically("c01", "adviser,students");
 * }</pre>
 *
 * <h2>为什么这样拆</h2>
 * <ul>
 *     <li>查询是调用频率最高的一块, 也是最常被改的一块(加过滤、加排序、改分页).
 *         单独成文件后, 改排序规则只影响这一个文件, 写路径不受牵连.</li>
 *     <li>排序校验集中在这里, 而不是散在 SQL 里: order by 是注入面里最容易被忽略的一个,
 *         必须在拼语句之前就把字段名解析干净, 解析不出来就抛 500002, 绝不让原始字符串进 SQL.</li>
 *     <li>条件字符串走 {@link #resolveMainCondition}: 列表查询、计数、条件删除三处共用同一套解析,
 *         保证"能查出来的就能删掉", 不会出现两套语义.</li>
 * </ul>
 *
 * @param <T> 实体 Model 类型
 * @author 朱峰
 */
public interface QueryOperations<T extends com.redmount.template.core.BaseDO> extends RelationOperations<T> {

    /**
     * 取单个实体.
     * <p>
     * 主键为空直接返回 null; 查不到也返回 null, 不抛异常——"没有"是正常结果,
     * 由 Controller 决定要不要转成 404.
     *
     * @param pk        单个实体pk
     * @param relations 关系数据, 形如 {@code "adviser,students"}
     * @return 带关系数据的单个实体
     */
    default T getAutomatically(String pk, String relations) {
        if (StringUtils.isBlank(pk)) {
            return null;
        }
        Mapper mainMapper = mainMapper();
        if (mainMapper == null) {
            throw new RuntimeException(modelClass().getName() + "没有RelationData注解");
        }
        Object baseResult = mainMapper.selectOneById(pk);
        if (baseResult == null) {
            return null;
        }
        T model = ReflectUtil.cloneObj(baseResult, modelClass());
        initPresent(model);
        if (StringUtils.isBlank(relations)) {
            return model;
        }
        return getAutomaticallyWithModel(model, relations);
    }

    /**
     * 给单个实体挂关系.
     * <p>
     * 与 {@link #getAutomatically} 的区别是不查主表: 实体已经在手上(比如是别的实体的子项),
     * 只需要把它自己的关系补全.
     *
     * @param model     原始实体
     * @param relations 关系数据
     * @return 已经挂上关系的实体模型
     */
    default T getAutomaticallyWithModel(T model, String relations) {
        if (model == null) {
            return null;
        }
        initPresent(model);
        if (StringUtils.isBlank(relations)) {
            return model;
        }
        RelationSpec spec = RelationSpec.parse(relations);
        if (spec.isEmpty()) {
            return model;
        }
        loadRelations(Collections.singletonList(model), spec.roots());
        return afterGetModel(model, relations);
    }

    /**
     * 取符合条件的实体列表(不带关系).
     * <p>
     * 关键字走 {@code @Keywords} 标记的列做 OR LIKE; 条件串小驼峰转下划线后
     * 允许写关系路径(改写成 exists 子查询); 排序经 {@link #applyOrderBy} 校验.
     *
     * @param keywords  关键字
     * @param condition 条件
     * @param orderBy   排序
     * @param page      页码
     * @param size      每页条数
     * @return 带排序和条件的数据实体列表
     */
    @SuppressWarnings("unchecked")
    default PageResult<T> listAutomaticallyWithoutRelations(String keywords, String condition, String orderBy, int page, int size) {
        int safePage = normalizePage(page);
        int safeSize = normalizeSize(size);
        Mapper mainMapper = mainMapper();
        QueryWrapper query = QueryWrapper.create();
        List<Field> fields = ReflectUtil.getKeywordsFields(modelClass());
        if (StringUtils.isNotBlank(keywords)) {
            List<String> keywordParts = new ArrayList<>();
            List<Object> keywordArgs = new ArrayList<>();
            for (Field field : fields) {
                if (field.getType() != String.class) {
                    throw new IllegalArgumentException("@Keywords 注解只能标记在String类型的字段上:" + field);
                }
                keywordParts.add(column(field.getName()) + " LIKE ?");
                keywordArgs.add("%" + keywords + "%");
            }
            if (!keywordParts.isEmpty()) {
                query.and("(" + String.join(" OR ", keywordParts) + ")", keywordArgs.toArray());
            }
        }
        if (StringUtils.isNotBlank(condition)) {
            query.and("(" + resolveMainCondition(condition) + ")");
        }
        applyOrderBy(query, orderBy);
        Page<Object> resultPage = mainMapper.paginate(safePage, safeSize, query);
        return PageResult.of(resultPage).map(item -> {
            T model = (T) ReflectUtil.cloneObj(item, modelClass());
            initPresent(model);
            return model;
        });
    }

    /**
     * 通过pk查找实体.
     * <p>
     * 注意: 这里返回的是 DO 的原始对象(强转成 T), 不做 Model 转换.
     * 需要 Model 的派生字段时用 {@link #getAutomatically}.
     *
     * @param id 实体pk
     * @return 实体, 如果未查到, 将返回null
     */
    @SuppressWarnings("unchecked")
    default T findById(String id) {
        Mapper mainMapper = mainMapper();
        return (T) mainMapper.selectOneById(id);
    }

    /**
     * 通过某个字段查找, value 需符合 unique 约束.
     *
     * @param fieldName 需要匹配的字段(数据库中的)
     * @param value     匹配值
     * @return 符合条件的单个对象
     * @throws TooManyResultsException 结果过多异常
     */
    @SuppressWarnings("unchecked")
    default T findBy(String fieldName, Object value) throws TooManyResultsException {
        Mapper mainMapper = mainMapper();
        return (T) mainMapper.selectOneByQuery(QueryWrapper.create().eq(column(fieldName), value));
    }

    /**
     * 通过多个ID查找, eg：ids -> "1,2,3,4".
     *
     * @param ids id列表
     * @return 符合条件的对象List
     */
    @SuppressWarnings("unchecked")
    default List<T> findByIds(String ids) {
        Mapper mainMapper = mainMapper();
        return mainMapper.selectListByIds(splitIds(ids));
    }

    /**
     * 根据条件查找.
     *
     * @param condition 查询条件
     * @return 符合条件的对象List
     */
    @SuppressWarnings("unchecked")
    default List<T> findByCondition(QueryWrapper condition) {
        Mapper mainMapper = mainMapper();
        return mainMapper.selectListByQuery(condition);
    }

    /**
     * 取全表.
     *
     * @return 全表对象List
     */
    @SuppressWarnings("unchecked")
    default List<T> findAll() {
        Mapper mainMapper = mainMapper();
        return mainMapper.selectAll();
    }

    /**
     * 根据条件字符串取数量.
     *
     * @param conditionString 条件字符串
     * @return 符合条件的数量
     */
    default int getCountByCondition(String conditionString) {
        QueryWrapper condition = QueryWrapper.create();
        if (StringUtils.isNotBlank(conditionString)) {
            // 和列表查询走同一套条件解析, 关联路径同样生效
            condition.and(resolveMainCondition(conditionString));
        }
        return getCountByCondition(condition);
    }

    /**
     * 根据条件取数量.
     *
     * @param condition condition对象
     * @return 符合条件的数量
     */
    default int getCountByCondition(QueryWrapper condition) {
        Mapper mainMapper = mainMapper();
        return (int) mainMapper.selectCountByQuery(condition);
    }

    /**
     * 应用排序参数, 支持 "updated desc" / "name asc, created desc" 形式.
     * <p>
     * 排序字符串来自前端, 必须在这里就校验干净: 直接拼进 SQL 的 order by 是所有
     * 注入面里最容易被忽略的一个。校验不通过时抛 500002(开发期错误),
     * 而不是让它漏到数据库再变成 500001。
     * <p>
     * 字段名接受属性名(驼峰)与列名(下划线)两种写法, 均被归一成真实列名后再拼接。
     * 形如 {@code adviser.name} 的关系字段走标量子查询, 只允许一对一关系。
     *
     * @param query   查询包装器
     * @param orderBy 排序字符串
     */
    default void applyOrderBy(QueryWrapper query, String orderBy) {
        if (StringUtils.isBlank(orderBy)) {
            return;
        }
        String[] items = orderBy.split(",");
        if (items.length > ProjectConstant.MAX_ORDER_BY_ITEMS) {
            throw orderByError("排序字段过多, 最多 " + ProjectConstant.MAX_ORDER_BY_ITEMS + " 个, 实际 " + items.length + " 个");
        }
        Map<String, String> allowed = orderableColumns();
        for (String item : items) {
            String trimmed = item.trim();
            if (StringUtils.isBlank(trimmed)) {
                throw orderByError("排序表达式中有空白项: [" + orderBy + "]");
            }
            String[] pair = trimmed.split("\\s+");
            if (pair.length > 2) {
                throw orderByError("排序项格式应为 \"字段名\" 或 \"字段名 asc|desc\", 实际为 [" + trimmed + "]");
            }
            String field = pair[0].trim();
            boolean asc = true;
            if (pair.length == 2) {
                String direction = pair[1].trim().toLowerCase(Locale.ROOT);
                if (!"asc".equals(direction) && !"desc".equals(direction)) {
                    throw orderByError("排序方向只能是 asc 或 desc, 实际为 [" + pair[1] + "]");
                }
                asc = "asc".equals(direction);
            }
            String columnName = resolveOrderColumn(field, allowed);
            if (columnName != null) {
                query.orderBy(columnName, asc);
                continue;
            }
            // 关系排序: adviser.name -> 标量子查询。已在这里解析过路径与列, 故可视为安全片段
            String relationExpression = RelationConditionResolver.buildOrderExpression(modelClass(), field);
            if (relationExpression != null) {
                query.orderByUnSafely(relationExpression + (asc ? " asc" : " desc"));
                continue;
            }
            throw orderByError("不支持的排序字段 [" + field + "], 可用字段: " + String.join(", ", allowed.keySet())
                    + "; 关系字段按 \"关系属性.字段\" 排序, 仅支持一对一关系");
        }
    }

    /**
     * 可以被 order by 的列名.
     * <p>
     * 同时登记"属性名(驼峰)"与"列名(下划线)"两种写法, 二者都指向同一条真实列,
     * 前端传 {@code clazzPk} 或 {@code clazz_pk} 都能排序。
     * <p>
     * 真实列名优先取 {@code @Column} 注解上的值(用于字段名与列名不完全对应的场景),
     * 注解未指定时才按驼峰转下划线推导。{@code @Column(ignore = true)} 的字段
     * 不是真实列, 直接排除。
     *
     * @return 可排序写法(驼峰或下划线)到真实列名的映射, 保持字段声明顺序
     */
    default Map<String, String> orderableColumns() {
        Map<String, String> columns = new LinkedHashMap<>();
        for (Field field : ReflectUtil.getFieldList(baseDOClass())) {
            Column column = field.getAnnotation(Column.class);
            if (column != null && column.ignore()) {
                continue;
            }
            String columnName = column != null && StringUtils.isNotBlank(column.value())
                    ? column.value()
                    : column(field.getName());
            columns.putIfAbsent(field.getName(), columnName);
            columns.putIfAbsent(columnName, columnName);
        }
        return columns;
    }

    /**
     * 把前端传入的排序字段解析成真实列名.
     * <p>
     * 依次尝试: 原样命中(驼峰或下划线)、小写后命中。解析不出返回 null,
     * 由调用方抛 500002, 绝不把未识别的字符串拼进 SQL。
     *
     * @param field   前端传入的排序字段
     * @param allowed {@link #orderableColumns()} 的可排序映射
     * @return 真实列名, 无法识别时返回 null
     */
    default String resolveOrderColumn(String field, Map<String, String> allowed) {
        String columnName = allowed.get(field);
        if (columnName != null) {
            return columnName;
        }
        return allowed.get(field.toLowerCase(Locale.ROOT));
    }

    /**
     * 构造排序参数错误.
     *
     * @param reason 具体原因
     * @return 业务异常
     */
    default ServiceException orderByError(String reason) {
        return new ServiceException(500002, reason);
    }
}