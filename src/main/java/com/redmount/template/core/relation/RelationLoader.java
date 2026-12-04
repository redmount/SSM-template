package com.redmount.template.core.relation;

import com.redmount.template.core.BaseDO;
import com.redmount.template.core.Mapper;
import com.redmount.template.core.ProjectConstant;
import com.redmount.template.core.annotation.LogicDelete;
import com.redmount.template.core.annotation.RelationData;
import com.redmount.template.core.exception.ServiceException;
import com.redmount.template.core.query.RelationPathNode;
import com.redmount.template.util.ReflectUtil;
import org.apache.commons.lang3.StringUtils;
import org.apache.ibatis.exceptions.TooManyResultsException;
import org.apache.ibatis.session.SqlSession;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tk.mybatis.mapper.entity.Condition;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 关系装载器: 单条装载 + 列表批量装载.
 * <p>
 * 批量装载是这里的重点: 以前给列表挂关系是对每条记录各查一次(N+1), 10 条班级带 4 个关系就是 40 条 SQL;
 * 现在按"父 pk 集合 in (...) 一次查一层"的方式装载, 同样的数据只需 4 条 SQL.
 * <p>
 * 单条装载与批量装载共用同一套实现(单条 = 只有一个元素的批量), 保证两条路径的语义不会走偏.
 *
 * @author 朱峰
 */
public class RelationLoader {

    private static final Logger log = LoggerFactory.getLogger(RelationLoader.class);

    /**
     * 主实体(或当前层实体)的类, 用于异常提示
     */
    private final Class<?> modelClass;

    /**
     * 共用主实体的 SqlSession
     */
    private final SqlSession sqlSession;

    public RelationLoader(Class<?> modelClass, SqlSession sqlSession) {
        this.modelClass = modelClass;
        this.sqlSession = sqlSession;
    }

    /**
     * 给一批实体挂关系(批量装载)
     *
     * @param models 同一类的实体列表
     * @param nodes  关系路径树
     */
    public void loadBatch(List<?> models, Map<String, RelationPathNode> nodes) {
        if (models == null || models.isEmpty() || nodes == null || nodes.isEmpty()) {
            return;
        }
        Class<?> currentClass = resolveClass(models);
        for (RelationPathNode node : nodes.values()) {
            Field field = resolveField(models, node.getField());
            if (field == null) {
                // 关系名拼错必须报错: 静默忽略会让调用方以为"这个关系本来就没有数据"
                throw new ServiceException(100010);
            }
            RelationData annotation = field.getAnnotation(RelationData.class);
            if (annotation == null || annotation.isRelation()) {
                throw new ServiceException(100010);
            }

            if (annotation.isOneToMany()) {
                loadOneToMany(models, field, annotation, null);
            } else if (annotation.isManyToMany()) {
                loadManyToMany(models, field, annotation, null);
            } else {
                loadOneToOne(models, field, annotation, null);
            }

            if (node.hasChildren()) {
                // 从实体上取回"已经按字段声明类型转换过"的值再往下递归,
                // 否则拿到的是裸 DO, 下一层会因为"不是 Model"而停住
                List<Object> loaded = new ArrayList<>();
                for (Object model : models) {
                    Object value = ReflectUtil.getFieldValue(model, field.getName());
                    if (value instanceof Collection) {
                        loaded.addAll((Collection<?>) value);
                    } else if (value != null) {
                        loaded.add(value);
                    }
                }
                recurse(loaded, currentClass, node.getField(), node.getChildren());
            }
        }
    }

    /**
     * 给单个实体挂关系, 与批量装载同语义
     *
     * @param model 实体
     * @param nodes 关系路径树
     */
    public void loadOne(Object model, Map<String, RelationPathNode> nodes) {
        if (model == null || nodes == null || nodes.isEmpty()) {
            return;
        }
        loadBatch(List.of(model), nodes);
    }

    /**
     * 一对一: 支持"从表持外键"(mainProperty) 与 "主表持外键"(foreignProperty) 两种声明
     *
     * @param models     一批主实体
     * @param field      关系字段
     * @param annotation 字段上的关系声明
     * @param base       外部附加条件, 仅单条装载时可用
     * @return 装载结果(列表或 null)
     */
    public Object loadOneToOne(List<?> models, Field field, RelationData annotation, Condition base) {
        Mapper mapper = initMapperByMapperClass(annotation.baseDOMapperClass());
        List<Object> result = new ArrayList<>();

        if (StringUtils.isNotBlank(annotation.mainProperty())) {
            // 子表记录里存着主表的 pk: 用主 pk 集合一次查出全部子记录
            String mainProperty = annotation.mainProperty();
            Map<String, List<Object>> byMainPk = groupBy(
                    selectIn(mapper, annotation.baseDOClass(), mainProperty, collectPks(models),
                            annotation.baseDOClass(), field, base), mainProperty);
            for (Object model : models) {
                List<Object> children = byMainPk.getOrDefault(pkOf(model), List.of());
                if (children.size() > 1) {
                    throw new TooManyResultsException("查询出的结果过多:表:" + annotation.baseDOClass()
                            + ",字段:" + mainProperty + ",值:" + pkOf(model));
                }
                Object child = children.isEmpty() ? null : children.get(0);
                result.add(child);
                ReflectUtil.setFieldValue(model, field.getName(),
                        child == null ? null : convertToFieldType(child, field));
            }
            return result;
        }

        if (StringUtils.isNotBlank(annotation.foreignProperty())) {
            // 主表自己存着子表的 pk: 收集所有外键值, 用 pk in (...) 一次查
            String foreignProperty = annotation.foreignProperty();
            Set<String> foreignKeys = new LinkedHashSet<>();
            for (Object model : models) {
                Object foreignKey = ReflectUtil.getFieldValue(model, foreignProperty);
                if (foreignKey != null) {
                    foreignKeys.add(foreignKey.toString());
                }
            }
            Map<String, Object> byPk = indexByPk(selectIn(mapper, annotation.baseDOClass(),
                    ProjectConstant.PRIMARY_KEY_FIELD_NAME, foreignKeys, annotation.baseDOClass(), field, base));
            for (Object model : models) {
                Object foreignKey = ReflectUtil.getFieldValue(model, foreignProperty);
                Object child = foreignKey == null ? null : byPk.get(foreignKey.toString());
                if (child != null) {
                    result.add(child);
                    ReflectUtil.setFieldValue(model, field.getName(),
                            isModelClass(field.getType()) && !field.getType().isInstance(child)
                                    ? ReflectUtil.cloneObj(child, field.getType())
                                    : child);
                }
            }
            return result;
        }

        // 两边都没声明外键, 无从装载
        return result;
    }

    /**
     * 一对多: 子表记录里存着主表 pk
     *
     * @param models     一批主实体
     * @param field      关系字段
     * @param annotation 字段上的关系声明
     * @param base       外部附加条件, 仅单条装载时可用
     * @return 装载出来的子实体(全部批次的总和)
     */
    public List<Object> loadOneToMany(List<?> models, Field field, RelationData annotation, Condition base) {
        Mapper mapper = initMapperByMapperClass(annotation.baseDOMapperClass());
        String mainProperty = annotation.mainProperty();
        Map<String, List<Object>> byMainPk = groupBy(
                selectIn(mapper, annotation.baseDOClass(), mainProperty, collectPks(models),
                        annotation.baseDOClass(), field, base), mainProperty);
        List<Object> all = new ArrayList<>();
        for (Object model : models) {
            List<Object> children = byMainPk.getOrDefault(pkOf(model), new ArrayList<>());
            all.addAll(children);
            ReflectUtil.setFieldValue(model, field.getName(), convertToFieldType(children, field));
        }
        return all;
    }

    /**
     * 多对多: 先查关系表(父 pk 集合), 再按目标 pk 集合查目标实体, 同时回填关系描述数据
     *
     * @param models     一批主实体
     * @param field      关系字段
     * @param annotation 字段上的关系声明
     * @param base       外部附加条件, 仅单条装载时可用
     * @return 装载出来的目标实体(全部批次的总和)
     */
    public List<Object> loadManyToMany(List<?> models, Field field, RelationData annotation, Condition base) {
        List<Object> all = new ArrayList<>();
        Set<String> mainPks = collectPks(models);
        if (mainPks.isEmpty()) {
            return all;
        }
        Mapper relationMapper = initMapperByMapperClass(annotation.relationDOMapperClass());
        String mainProperty = annotation.mainProperty();
        String foreignProperty = annotation.foreignProperty();

        Condition relationCondition = new Condition(annotation.relationDOClass());
        relationCondition.createCriteria().andIn(mainProperty, mainPks);
        List<Object> relationRows = castList(relationMapper.selectByCondition(relationCondition));

        Map<String, List<Object>> rowsByMainPk = groupBy(relationRows, mainProperty);
        Set<String> targetPks = new LinkedHashSet<>();
        for (Object row : relationRows) {
            Object targetPk = ReflectUtil.getFieldValue(row, foreignProperty);
            if (targetPk != null) {
                targetPks.add(targetPk.toString());
            }
        }

        Map<String, Object> targetByPk = new LinkedHashMap<>();
        if (!targetPks.isEmpty()) {
            Mapper targetMapper = initMapperByMapperClass(annotation.baseDOMapperClass());
            targetByPk = indexByPk(selectIn(targetMapper, annotation.baseDOClass(),
                    ProjectConstant.PRIMARY_KEY_FIELD_NAME, targetPks, elementClass(field, annotation), field, base));
        }

        // 关系描述数据字段声明在 Model 上(如 ClazzModel.course), 不在 DO 上, 必须按元素类型找
        Class<?> elementClass = elementClass(field, annotation);
        Field relationDataField = ReflectUtil.getRelationDataField(elementClass, annotation.relationDOClass());
        if (relationDataField == null && !elementClass.equals(annotation.baseDOClass())) {
            relationDataField = ReflectUtil.getRelationDataField(annotation.baseDOClass(), annotation.relationDOClass());
        }

        for (Object model : models) {
            List<Object> rows = rowsByMainPk.getOrDefault(pkOf(model), List.of());
            List<Object> attached = new ArrayList<>();
            for (Object row : rows) {
                Object targetPk = ReflectUtil.getFieldValue(row, foreignProperty);
                Object target = targetPk == null ? null : targetByPk.get(targetPk.toString());
                if (target == null) {
                    continue;
                }
                Object payload = ReflectUtil.cloneObj(target, elementClass);
                if (relationDataField != null && hasRelationBusinessData(row, mainProperty, foreignProperty)) {
                    // 关系表这一行除主键/时间戳/两端外键外还有业务数据, 才挂上去, 避免 "course":{} 这种噪音
                    ReflectUtil.setFieldValue(row, ProjectConstant.PRIMARY_KEY_FIELD_NAME, null);
                    ReflectUtil.setFieldValue(payload, relationDataField.getName(), row);
                }
                attached.add(payload);
            }
            all.addAll(attached);
            ReflectUtil.setFieldValue(model, field.getName(),
                    rows.isEmpty() ? null : convertToFieldType(attached, field));
        }
        return all;
    }

    /**
     * 按父 pk 集合一次性查询子表
     *
     * @param mapper     子表 Mapper
     * @param doClass    子表 DO
     * @param column     用于 in 的列(小驼峰属性名)
     * @param values     取值集合
     * @param logicCheck 用来判断是否要过滤逻辑删除的类(字段声明类型)
     * @param field      关系字段
     * @param base       外部附加条件
     * @return 查出来的子表行
     */
    private List<Object> selectIn(Mapper mapper, Class<?> doClass, String column, Collection<String> values,
                                  Class<?> logicCheck, Field field, Condition base) {
        if (values == null || values.isEmpty()) {
            return new ArrayList<>();
        }
        Condition condition = base != null ? base : new Condition(doClass);
        if (base == null) {
            condition.createCriteria().andIn(column, values);
        } else {
            condition.and().andIn(column, values);
        }
        if (logicCheck != null && logicCheck.isAnnotationPresent(LogicDelete.class)) {
            condition.and().andNotEqualTo(ProjectConstant.TOMSTONED_FIELD, true)
                    .orIsNull(ProjectConstant.TOMSTONED_FIELD);
        }
        return castList(mapper.selectByCondition(condition));
    }

    /**
     * 对装载结果继续往下挂关系
     *
     * @param loaded       上一层装载出来的对象
     * @param currentClass 上一层实体类, 仅用于日志
     * @param fieldName    关系字段名, 仅用于日志
     * @param children     下一层关系
     */
    private void recurse(List<Object> loaded, Class<?> currentClass, String fieldName, Map<String, RelationPathNode> children) {
        Map<Class<?>, List<Object>> byClass = new LinkedHashMap<>();
        for (Object item : loaded) {
            if (item == null) {
                continue;
            }
            if (!isModelClass(item.getClass())) {
                // 裸 DO 不带关系字段, 也没被开发者扩展成 Model, 到此为止
                log.warn("{}.{} 取到的是 {} (非 Model), 不再往下展开", currentClass.getSimpleName(), fieldName,
                        item.getClass().getSimpleName());
                return;
            }
            byClass.computeIfAbsent(item.getClass(), k -> new ArrayList<>()).add(item);
        }
        byClass.forEach((clazz, list) -> loadBatch(list, children));
    }

    /**
     * 把一批对象按某个属性分组
     *
     * @param rows     数据行
     * @param property 分组属性
     * @return 属性值 -> 数据行
     */
    private Map<String, List<Object>> groupBy(List<Object> rows, String property) {
        Map<String, List<Object>> grouped = new LinkedHashMap<>();
        for (Object row : rows) {
            Object key = ReflectUtil.getFieldValue(row, property);
            if (key == null) {
                continue;
            }
            grouped.computeIfAbsent(key.toString(), k -> new ArrayList<>()).add(row);
        }
        return grouped;
    }

    /**
     * 把一批对象按 pk 建索引
     *
     * @param rows 数据行
     * @return pk -> 数据行
     */
    private Map<String, Object> indexByPk(List<Object> rows) {
        Map<String, Object> indexed = new LinkedHashMap<>();
        for (Object row : rows) {
            Object pk = ReflectUtil.getFieldValue(row, ProjectConstant.PRIMARY_KEY_FIELD_NAME);
            if (pk != null) {
                indexed.put(pk.toString(), row);
            }
        }
        return indexed;
    }

    private Set<String> collectPks(List<?> models) {
        Set<String> pks = new LinkedHashSet<>();
        for (Object model : models) {
            String pk = pkOf(model);
            if (pk != null) {
                pks.add(pk);
            }
        }
        return pks;
    }

    private String pkOf(Object model) {
        Object pk = ReflectUtil.getFieldValue(model, ProjectConstant.PRIMARY_KEY_FIELD_NAME);
        return pk == null ? null : pk.toString();
    }

    private Mapper initMapperByMapperClass(Class mapperClass) {
        try {
            return (Mapper) sqlSession.getMapper(mapperClass);
        } catch (Exception e) {
            throw new RuntimeException("初始化Mapper失败:" + mapperClass.getName(), e);
        }
    }

    @SuppressWarnings("unchecked")
    private List<Object> castList(Object result) {
        if (result == null) {
            return new ArrayList<>();
        }
        return new ArrayList<>((List<Object>) result);
    }

    private Class<?> resolveClass(List<?> models) {
        for (Object model : models) {
            if (model != null) {
                return model.getClass();
            }
        }
        return modelClass;
    }

    private Field resolveField(List<?> models, String fieldName) {
        for (Object model : models) {
            if (model != null) {
                Field field = ReflectUtil.getDeclaredField(model, fieldName);
                if (field != null) {
                    return field;
                }
            }
        }
        return null;
    }

    /**
     * 关系字段的元素类型: 优先取泛型声明, 取不到退回 DO 类型
     */
    private Class<?> elementClass(Field field, RelationData annotation) {
        Class<?> element = resolveListElementType(field);
        return element == null ? annotation.baseDOClass() : element;
    }

    /**
     * 判断一个类是不是 Model(带类级 @RelationData 且指向另一个 DO)
     */
    private boolean isModelClass(Class<?> clazz) {
        if (clazz == null || clazz.isInterface() || Modifier.isAbstract(clazz.getModifiers())) {
            return false;
        }
        RelationData annotation = clazz.getAnnotation(RelationData.class);
        return annotation != null && !annotation.baseDOClass().equals(clazz);
    }

    /**
     * 关系数据回填前, 按字段声明的类型把裸 DO 换成 Model.
     * 字段声明为 List&lt;ExamModel&gt; 时, 若直接塞入查出来的 TestExam,
     * 下一层递归会因为"它不是 Model"而停住, 多级 relations 只能展开第一层.
     */
    @SuppressWarnings("unchecked")
    private Object convertToFieldType(Object value, Field field) {
        if (value == null) {
            return null;
        }
        if (!(value instanceof List)) {
            Class<?> targetClass = field.getType();
            if (isModelClass(targetClass) && !targetClass.isInstance(value)) {
                return ReflectUtil.cloneObj(value, targetClass);
            }
            return value;
        }
        Class<?> elementClass = resolveListElementType(field);
        List<?> source = (List<?>) value;
        if (elementClass == null || !isModelClass(elementClass)) {
            return source;
        }
        List<Object> converted = new ArrayList<>(source.size());
        for (Object item : source) {
            if (item == null || elementClass.isInstance(item)) {
                converted.add(item);
            } else {
                converted.add(ReflectUtil.cloneObj(item, elementClass));
            }
        }
        return converted;
    }

    /**
     * 取 List 字段的泛型元素类型
     */
    private Class<?> resolveListElementType(Field field) {
        Type genericType = field.getGenericType();
        if (!(genericType instanceof ParameterizedType)) {
            return null;
        }
        Type argument = ((ParameterizedType) genericType).getActualTypeArguments()[0];
        if (argument instanceof Class) {
            return (Class<?>) argument;
        }
        if (argument instanceof ParameterizedType) {
            Type rawType = ((ParameterizedType) argument).getRawType();
            if (rawType instanceof Class) {
                return (Class<?>) rawType;
            }
        }
        return null;
    }

    /**
     * 判断一行关系数据除了主键/时间戳/两端外键之外是否还有业务内容
     */
    private boolean hasRelationBusinessData(Object relationDO, String mainProperty, String foreignProperty) {
        for (Field relationField : ReflectUtil.getFieldList(relationDO.getClass())) {
            String fieldName = relationField.getName();
            if (ProjectConstant.PRIMARY_KEY_FIELD_NAME.equals(fieldName)
                    || ProjectConstant.CREATED_FIELD_NAME.equals(fieldName)
                    || ProjectConstant.UPDATED_FIELD_NAME.equals(fieldName)
                    || fieldName.equals(mainProperty)
                    || fieldName.equals(foreignProperty)) {
                continue;
            }
            if (ReflectUtil.getFieldValue(relationDO, fieldName) != null) {
                return true;
            }
        }
        return false;
    }

    /**
     * 兜底: 把一批 DO 克隆成指定类型(给外部调用方复用)
     */
    public static List<Object> cloneAll(Collection<?> source, Class<?> targetClass) {
        List<Object> result = new ArrayList<>();
        if (source == null) {
            return result;
        }
        for (Object item : source) {
            result.add(targetClass.isInstance(item) ? item : ReflectUtil.cloneObj(item, targetClass));
        }
        return result;
    }
}