package com.redmount.template.core.support;

import com.mybatisflex.core.paginate.Page;
import com.mybatisflex.core.query.QueryWrapper;
import com.mybatisflex.core.table.TableInfo;
import com.mybatisflex.core.table.TableInfoFactory;
import com.redmount.template.core.BaseDO;
import com.redmount.template.core.Mapper;
import com.redmount.template.core.ModelService;
import com.redmount.template.core.PageResult;
import com.redmount.template.core.ProjectConstant;
import com.redmount.template.core.RelationLoadContext;
import com.redmount.template.core.RelationSpec;
import com.redmount.template.core.annotation.RelationData;
import com.redmount.template.core.exception.ServiceException;
import com.redmount.template.util.ReflectUtil;
import org.apache.commons.lang3.StringUtils;
import org.apache.ibatis.exceptions.TooManyResultsException;

import java.lang.reflect.Field;
import java.lang.reflect.ParameterizedType;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * 关系能力: 把实体上声明的一对一 / 一对多 / 多对多关系读出来、写回去.
 *
 * <h2>它负责什么</h2>
 * <ul>
 *     <li><b>批量装载</b>: {@link #loadRelations} 按关系树逐层下钻, 每一层只发固定条数的 SQL</li>
 *     <li><b>单个装载</b>: 九个 {@code load*Relation} 重载, 供后台按需补数据</li>
 *     <li><b>写入</b>: 三个 {@code save*Relation} 与递归的 {@link #saveRelationDeep}</li>
 *     <li><b>关系的"解除"</b>: 一对多先清外键再重挂, 多对多先删中间表记录再重建</li>
 * </ul>
 *
 * <h2>使用样例</h2>
 * <pre>{@code
 * // 查询时带关系: /clazz/c01?relations=adviser,students.teacher
 * ClazzModel clazz = service.getAutomatically("c01", "adviser,students");
 *
 * // 后台只想补一个关系
 * service.loadOneToManyRelation(clazz, clazzField, "name like '张%'");
 *
 * // 保存时带关系: PUT /clazz {..., "students":[...]}
 * service.saveAutomatically(clazzModel, false);
 * }</pre>
 *
 * <h2>为什么这样拆</h2>
 * <ul>
 *     <li>关系这块是"最重、最容易改坏、也最少被业务改动"的一部分. 单独成文件后,
 *         改查询语义不会碰到它, 改它也不会误伤增删改查.</li>
 *     <li>装载统一走 {@link #queryRelationTargets}: 注解里配了 service 就交给业务层,
 *         没配就直接查 mapper. 这个分叉点只在这一处, 子类覆写 {@code listForRelationLoad}
 *         就能介入, 不用改框架代码.</li>
 *     <li>所有 mapper 都在方法内部现取成局部变量. 原来的写法是把 mapper 赋给实例字段
 *         再使用, service 又是单例, 两个并发请求会互相把对方的 mapper 覆盖掉;
 *         拆成接口后字段本来就访问不到, 顺手把这个隐患一并消掉了.</li>
 * </ul>
 *
 * @param <T> 实体 Model 类型
 * @author 朱峰
 */
public interface RelationOperations<T extends BaseDO> extends ModelServiceSupport<T> {

    /**
     * 批量解绑时单条 UPDATE 里最多放多少个父实体主键.
     * <p>
     * 只控制单条语句的长度, 与事务边界无关: 超出的部分拆成多条语句, 仍在同一个事务里。
     */
    int REFERENCE_BATCH_SIZE = 500;

    /**
     * 按关系树逐层装载关系数据(批量回填).
     * <p>
     * 与"一个实体发一次查询"的做法不同, 这里把这一层的所有父实体主键收集起来,
     * 一次 {@code IN} 查完再在内存里按外键分发, 所以每层只产生固定条数的 SQL,
     * 与父实体的数量无关.
     * <p>
     * relations 支持多层写法: {@code teachers.clazzes.adviser} —— 逐层深入, 父级自动带上.
     *
     * @param models 这一层的实体列表(同类型)
     * @param nodes  这一层需要装载的关系节点
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    default void loadRelations(List<?> models, Collection<RelationSpec.Node> nodes) {
        if (models == null || models.isEmpty() || nodes == null || nodes.isEmpty()) {
            return;
        }
        // 同一层的实体类型是一致的(由上一层的属性泛型决定), 取第一个即可
        Class<?> modelType = models.get(0).getClass();
        for (RelationSpec.Node node : nodes) {
            Field field = getRelationField(modelType, node.getName());
            if (field == null) {
                // 不是关系字段(或者关系描述数据容器), 与原逻辑一致, 直接忽略
                continue;
            }
            RelationData fieldAnnotation = field.getAnnotation(RelationData.class);
            if (fieldAnnotation.isOneToMany()) {
                loadOneToManyRelationBatch(models, field, fieldAnnotation);
            } else if (fieldAnnotation.isManyToMany()) {
                loadManyToManyRelationBatch(models, field, fieldAnnotation);
            } else {
                loadOneToOneRelationBatch(models, field, fieldAnnotation);
            }
            // 不管这次查出来有没有值, 都算"查过", 一并记进 _present
            markPresent(models, field.getName());
            if (!node.hasChildren()) {
                continue;
            }
            List<Object> children = new ArrayList<>();
            for (Object model : models) {
                Object value = ReflectUtil.getFieldValue(model, field.getName());
                if (value instanceof List) {
                    for (Object child : (List) value) {
                        if (child != null) {
                            children.add(child);
                        }
                    }
                } else if (value != null) {
                    children.add(value);
                }
            }
            loadRelations(children, node.getChildren());
        }
    }

    /**
     * 批量装载一对多关系: 子表按 mainProperty 一次 IN 查出, 再按外键分发到各父实体.
     *
     * @param models     父实体列表
     * @param field      关系属性
     * @param annotation 关系注解
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    default void loadOneToManyRelationBatch(List<?> models, Field field, RelationData annotation) {
        String mainFieldName = annotation.mainProperty();
        Class<?> elementType = getDeclaredElementType(field);
        List<String> parentPks = collectPks(models);
        Map<String, List<Object>> childrenByParent = new HashMap<>();
        if (!parentPks.isEmpty()) {
            QueryWrapper query = QueryWrapper.create();
            query.in(column(mainFieldName), parentPks);
            List children = queryRelationTargets(query, annotation, models, field, parentPks);
            for (Object child : children) {
                Object key = ReflectUtil.getFieldValue(child, mainFieldName);
                if (key == null) {
                    continue;
                }
                childrenByParent.computeIfAbsent(key.toString(), k -> new ArrayList<>())
                        .add(toDeclaredType(child, elementType));
            }
        }
        for (Object model : models) {
            String pk = ((BaseDO) model).getPk();
            ReflectUtil.setFieldValue(model, field.getName(),
                    childrenByParent.getOrDefault(pk, new ArrayList<>()));
        }
    }

    /**
     * 批量装载一对一关系.
     * <p>
     * 两种形态:
     * <ul>
     *     <li>主键在子表(mainProperty): 一次 IN 查子表, 按外键分发</li>
     *     <li>外键在主表(foreignProperty): 收集父实体的外键值, 一次按主键 IN 查子表</li>
     * </ul>
     *
     * @param models     父实体列表
     * @param field      关系属性
     * @param annotation 关系注解
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    default void loadOneToOneRelationBatch(List<?> models, Field field, RelationData annotation) {
        Class<?> targetType = field.getType();
        if (StringUtils.isNotBlank(annotation.mainProperty())) {
            String mainFieldName = annotation.mainProperty();
            List<String> parentPks = collectPks(models);
            Map<String, Object> targetByParent = new HashMap<>();
            if (!parentPks.isEmpty()) {
                QueryWrapper query = QueryWrapper.create();
                query.in(column(mainFieldName), parentPks);
                List targets = queryRelationTargets(query, annotation, models, field, parentPks);
                for (Object target : targets) {
                    Object key = ReflectUtil.getFieldValue(target, mainFieldName);
                    if (key == null) {
                        continue;
                    }
                    if (targetByParent.putIfAbsent(key.toString(), target) != null) {
                        throw new TooManyResultsException("查询出的结果过多:表:"
                                + annotation.baseDOClass() + ",字段:" + mainFieldName + ",值:" + key);
                    }
                }
            }
            for (Object model : models) {
                Object target = targetByParent.get(((BaseDO) model).getPk());
                ReflectUtil.setFieldValue(model, field.getName(),
                        target == null ? null : toDeclaredType(target, targetType));
            }
        } else if (StringUtils.isNotBlank(annotation.foreignProperty())) {
            String foreignFieldName = annotation.foreignProperty();
            Set<String> targetPks = new LinkedHashSet<>();
            for (Object model : models) {
                Object fk = ReflectUtil.getFieldValue(model, foreignFieldName);
                if (fk != null && StringUtils.isNotBlank(fk.toString())) {
                    targetPks.add(fk.toString());
                }
            }
            Map<String, Object> targetByPk = new HashMap<>();
            if (!targetPks.isEmpty()) {
                QueryWrapper query = QueryWrapper.create();
                query.in(column(ProjectConstant.PRIMARY_KEY_FIELD_NAME), new ArrayList<>(targetPks));
                List targets = queryRelationTargets(query, annotation, models, field, new ArrayList<>(targetPks));
                for (Object target : targets) {
                    targetByPk.put(((BaseDO) target).getPk(), target);
                }
            }
            for (Object model : models) {
                Object fk = ReflectUtil.getFieldValue(model, foreignFieldName);
                Object target = (fk == null || StringUtils.isBlank(fk.toString()))
                        ? null : targetByPk.get(fk.toString());
                ReflectUtil.setFieldValue(model, field.getName(),
                        target == null ? null : toDeclaredType(target, targetType));
            }
        }
    }

    /**
     * 批量装载多对多关系.
     * <p>
     * 两步查询: 中间表按 mainProperty 一次 IN 取出关系行, 目标表按主键一次 IN 取出实体,
     * 最后在内存里按关系行把实体挂到各自的父实体上, 并把关系描述数据(如角色)灌进子实体.
     *
     * @param models     父实体列表
     * @param field      关系属性
     * @param annotation 关系注解
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    default void loadManyToManyRelationBatch(List<?> models, Field field, RelationData annotation) {
        Class<?> elementType = getDeclaredElementType(field);
        String mainFieldName = annotation.mainProperty();
        String targetFieldName = annotation.foreignProperty();
        List<String> parentPks = collectPks(models);
        Map<String, List<Object>> relationsByParent = new HashMap<>();
        Set<String> targetPks = new LinkedHashSet<>();
        if (!parentPks.isEmpty()) {
            // 局部变量: 这个 mapper 只服务于中间表, 不能覆盖调用方手里的主表 mapper
            Mapper relationMapper = mapperOf(annotation.relationDOMapperClass());
            QueryWrapper query = QueryWrapper.create();
            query.in(column(mainFieldName), parentPks);
            List relations = relationMapper.selectListByQuery(query);
            for (Object relation : relations) {
                Object parentKey = ReflectUtil.getFieldValue(relation, mainFieldName);
                if (parentKey == null) {
                    continue;
                }
                relationsByParent.computeIfAbsent(parentKey.toString(), k -> new ArrayList<>()).add(relation);
                Object targetKey = ReflectUtil.getFieldValue(relation, targetFieldName);
                if (targetKey != null) {
                    targetPks.add(targetKey.toString());
                }
            }
        }
        Map<String, Object> targetByPk = new HashMap<>();
        if (!targetPks.isEmpty()) {
            QueryWrapper query = QueryWrapper.create();
            query.in(column(ProjectConstant.PRIMARY_KEY_FIELD_NAME), new ArrayList<>(targetPks));
            List targets = queryRelationTargets(query, annotation, models, field, new ArrayList<>(targetPks));
            for (Object target : targets) {
                targetByPk.put(((BaseDO) target).getPk(), target);
            }
        }
        // 子实体上是否有"关系描述数据"容器(比如参与角色)
        Field relationDataField = ReflectUtil.getRelationDataField(elementType, annotation.relationDOClass());
        for (Object model : models) {
            String pk = ((BaseDO) model).getPk();
            List<Object> children = new ArrayList<>();
            for (Object relation : relationsByParent.getOrDefault(pk, new ArrayList<>())) {
                Object targetKey = ReflectUtil.getFieldValue(relation, targetFieldName);
                if (targetKey == null) {
                    continue;
                }
                Object target = targetByPk.get(targetKey.toString());
                if (target == null) {
                    continue;
                }
                // 同一个目标实体可能被多个父实体引用, 必须各自持有一份实例, 否则关系数据会互相覆盖
                Object child;
                if (relationDataField != null || !elementType.isInstance(target)) {
                    child = ReflectUtil.cloneObj(target, elementType);
                } else {
                    child = target;
                }
                if (child == null) {
                    continue;
                }
                initPresent(child);
                if (relationDataField != null) {
                    ((BaseDO) relation).setPk(null);
                    initPresent(relation);
                    ReflectUtil.setFieldValue(child, relationDataField.getName(), relation);
                    markPresent(child, relationDataField.getName());
                }
                children.add(child);
            }
            ReflectUtil.setFieldValue(model, field.getName(), children);
        }
    }

    /**
     * 加载一对一关系数据.
     *
     * @param model 主实体对象
     * @param field 要取的属性
     * @return 增加了要取的属性的主实体对象
     */
    default T loadOneToOneRelation(T model, Field field) {
        return loadOneToOneRelation(model, field, (QueryWrapper) null);
    }

    /**
     * 按条件加载一对一关系, 主供后台使用.
     *
     * @param model           主实体对象
     * @param field           要加载的属性
     * @param conditionString 子属性的条件(小驼峰字符串形式)
     * @return 按条件加载之后的主实体对象
     */
    default T loadOneToOneRelation(T model, Field field, String conditionString) {
        QueryWrapper condition = getConditionByFieldAndConditionString(field, conditionString);
        if (condition == null) {
            return model;
        }
        return loadOneToOneRelation(model, field, condition);
    }

    /**
     * 按条件加载一对一关系, 主供后台使用.
     * <p>
     * 两种形态分别处理: mainProperty(主键在子表)按外键等值查; foreignProperty(外键在主表)
     * 拿父实体身上的外键值去查子表主键.
     *
     * @param model     主实体对象
     * @param field     要取的属性
     * @param condition 子属性的条件(小驼峰形式)
     * @return 按条件加载之后的主实体对象
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    default T loadOneToOneRelation(T model, Field field, QueryWrapper condition) {
        RelationData fieldRelationDataAnnotation = field.getAnnotation(RelationData.class);
        Mapper targetMapper = mapperOf(fieldRelationDataAnnotation.baseDOMapperClass());
        Object result;
        if (StringUtils.isNotBlank(fieldRelationDataAnnotation.mainProperty())) {
            String javaMainFieldName = fieldRelationDataAnnotation.mainProperty();
            if (condition == null) {
                condition = QueryWrapper.create();
            }
            condition.and(column(javaMainFieldName) + " = ?", model.getPk());
            result = targetMapper.selectListByQuery(condition);
            if (((List) result).size() > 1) {
                throw new TooManyResultsException("查询出的结果过多:表:" + fieldRelationDataAnnotation.baseDOClass() + ",字段:" + javaMainFieldName + ",值:" + model.getPk());
            }
            if (!((List) result).isEmpty()) {
                ReflectUtil.setFieldValue(model, field.getName(), ((List) result).get(0));
            } else {
                ReflectUtil.setFieldValue(model, field.getName(), null);
            }
        } else if (StringUtils.isNotBlank(fieldRelationDataAnnotation.foreignProperty())) {
            String javaMainFieldName = fieldRelationDataAnnotation.foreignProperty();
            String pk = (String) ReflectUtil.getFieldValue(model, javaMainFieldName);
            if (pk == null) {
                pk = "";
            }
            if (condition == null) {
                condition = QueryWrapper.create();
            }
            condition.and(column(ProjectConstant.PRIMARY_KEY_FIELD_NAME) + " = ?", pk);
            result = targetMapper.selectListByQuery(condition);
            if (!((List) result).isEmpty()) {
                if (((List) result).size() > 1) {
                    throw new TooManyResultsException();
                }
                result = ((List) result).get(0);
                result = ReflectUtil.cloneObj(result, field.getType());
                ReflectUtil.setFieldValue(model, field.getName(), result);
            }
        }
        return model;
    }

    /**
     * 加载一对多关系.
     *
     * @param model 主实体对象
     * @param field 要取的属性
     * @return 增加了要取的属性的主实体对象
     */
    default T loadOneToManyRelation(T model, Field field) {
        return loadOneToManyRelation(model, field, (QueryWrapper) null);
    }

    /**
     * 按条件加载一对多关系数据, 主供后台使用.
     *
     * @param model           主实体对象
     * @param field           需要加载的属性
     * @param conditionString 针对子实体的条件(小驼峰字符串形式)
     * @return 增加了子实体列表的主实体对象
     */
    default T loadOneToManyRelation(T model, Field field, String conditionString) {
        QueryWrapper condition = getConditionByFieldAndConditionString(field, conditionString);
        if (condition == null) {
            return model;
        }
        return loadOneToManyRelation(model, field, condition);
    }

    /**
     * 按条件加载一对多关系数据, 主供后台使用.
     *
     * @param model     主实体对象
     * @param field     需要加载的属性
     * @param condition 针对子实体的条件
     * @return 增加了子实体列表的主实体对象
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    default T loadOneToManyRelation(T model, Field field, QueryWrapper condition) {
        RelationData fieldAnnotation = field.getAnnotation(RelationData.class);
        Mapper targetMapper = mapperOf(fieldAnnotation.baseDOMapperClass());
        String javaMainFieldName = fieldAnnotation.mainProperty();
        if (condition == null) {
            condition = QueryWrapper.create();
        }
        condition.and(column(javaMainFieldName) + " = ?", model.getPk());
        Object result = targetMapper.selectListByQuery(condition);
        ReflectUtil.setFieldValue(model, field.getName(), result);
        return model;
    }

    /**
     * 加载多对多关系.
     *
     * @param model 主实体对象
     * @param field 要加载的属性
     * @return 增加了要加载的属性的主实体对象
     */
    default T loadManyToManyRelation(T model, Field field) {
        return loadManyToManyRelation(model, field, (QueryWrapper) null);
    }

    /**
     * 按条件加载多对多关系, 主供后台使用.
     *
     * @param model           主实体对象
     * @param field           要加载的属性
     * @param conditionString 子属性的条件(小驼峰字符串形式)
     * @return 按条件加载之后的主实体对象
     */
    default T loadManyToManyRelation(T model, Field field, String conditionString) {
        QueryWrapper condition = getConditionByFieldAndConditionString(field, conditionString);
        if (condition == null) {
            return model;
        }
        return loadManyToManyRelation(model, field, condition);
    }

    /**
     * 按条件加载多对多关系, 主供后台使用.
     * <p>
     * 先查中间表拿到目标主键, 再按主键查目标实体; 如果目标实体上有关系描述数据容器,
     * 一并灌进去(附带角色之类的字段).
     *
     * @param model     主实体对象
     * @param field     要加载的属性
     * @param condition 子属性的条件(小驼峰形式)
     * @return 按条件加载之后的主实体对象
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    default T loadManyToManyRelation(T model, Field field, QueryWrapper condition) {
        RelationData fieldRelationDataAnnotation = field.getDeclaredAnnotation(RelationData.class);
        Mapper relationMapper = mapperOf(fieldRelationDataAnnotation.relationDOMapperClass());
        String javaMainFieldName = fieldRelationDataAnnotation.mainProperty();
        Object result = null;
        QueryWrapper relationCondition = QueryWrapper.create()
                .eq(column(javaMainFieldName), model.getPk());
        Object relationResults = relationMapper.selectListByQuery(relationCondition);
        if (!((List) relationResults).isEmpty()) {
            List<String> targetPkList = new ArrayList<>();
            String javaTargetFieldName = fieldRelationDataAnnotation.foreignProperty();
            for (Object target : (List) relationResults) {
                targetPkList.add(Objects.requireNonNull(ReflectUtil.getFieldValue(target, javaTargetFieldName)).toString());
            }
            if (condition == null) {
                condition = QueryWrapper.create();
            }
            condition.in(column(ProjectConstant.PRIMARY_KEY_FIELD_NAME), targetPkList);
            Class realSlaveDOClass;
            try {
                realSlaveDOClass = Class.forName(((ParameterizedType) field.getGenericType()).getActualTypeArguments()[0].getTypeName());
            } catch (ClassNotFoundException e) {
                throw new ServiceException("无法解析关系属性 " + field.getName() + " 的元素类型");
            }
            Mapper targetMapper = mapperOf(fieldRelationDataAnnotation.baseDOMapperClass());
            result = targetMapper.selectListByQuery(condition);
            Field relationDataField = ReflectUtil.getRelationDataField(realSlaveDOClass, fieldRelationDataAnnotation.relationDOClass());
            if (relationDataField != null) {
                result = fillRelationData(field, relationDataField, realSlaveDOClass, (List) relationResults, (List) result);
            }
        }
        ReflectUtil.setFieldValue(model, field.getName(), result);
        return model;
    }

    /**
     * 保存实体中的一对一关系.
     * <p>
     * 外键在主表: 把对方的 pk 写到自己身上(主表行的落库由调用方负责).
     * 外键在子表: 把子实体存下来, 并把父实体主键写到它的外键列.
     *
     * @param model 主实体
     * @param field 需要保存的字段
     * @return 保存后的主实体
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    default T saveOneToOneRelation(T model, Field field) {
        RelationData currentFieldRelationDataAnnotation = field.getAnnotation(RelationData.class);
        Object currentFieldValue = ReflectUtil.getFieldValue(model, field.getName());
        if (StringUtils.isNotBlank(currentFieldRelationDataAnnotation.foreignProperty())) {
            String javaTargetFieldName = currentFieldRelationDataAnnotation.foreignProperty();
            assert currentFieldValue != null;
            ReflectUtil.setFieldValue(model, javaTargetFieldName, ((BaseDO) currentFieldValue).getPk());
        }
        if (StringUtils.isNotBlank(currentFieldRelationDataAnnotation.mainProperty())) {
            Mapper targetMapper = mapperOf(currentFieldRelationDataAnnotation.baseDOMapperClass());
            BaseDO targetObject = null;
            try {
                targetObject = (BaseDO) currentFieldRelationDataAnnotation.baseDOClass().getDeclaredConstructor().newInstance();
                targetObject = ReflectUtil.cloneObj(currentFieldValue, targetObject.getClass());
            } catch (ReflectiveOperationException e) {
                throw new ServiceException("一对一关系保存失败: " + e.getMessage());
            }
            assert targetObject != null;
            String pk = (String) ReflectUtil.getFieldValue(currentFieldValue, ProjectConstant.PRIMARY_KEY_FIELD_NAME);
            boolean isNewPk = false;
            if (StringUtils.isBlank(pk)) {
                pk = UUID.randomUUID().toString();
                isNewPk = true;
            }
            targetObject.setPk(pk);
            ReflectUtil.setFieldValue(targetObject, currentFieldRelationDataAnnotation.mainProperty(), model.getPk());
            ReflectUtil.setFieldValue(targetObject, "updated", new Date());
            targetObject.setUpdated(new Date());
            if (isNewPk) {
                targetObject.setCreated(new Date());
                targetMapper.insert(targetObject);
            } else {
                targetMapper.update(targetObject, true);
            }
        }
        return model;
    }

    /**
     * 保存实体中的一对多关系(子实体中记录了主实体的pk).
     * <p>
     * 语义是"传入的列表就是该父实体名下的全部子项": 先把这批子项原来指向该父实体的外键清成 NULL,
     * 再把列表里的子项重新挂上来. 所以列表里没有的子项就等于被移出了关系.
     *
     * @param model 主实体
     * @param field 需要保存的字段
     * @return 保存后的主实体
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    default T saveOneToManyRelation(T model, Field field) {
        List currentFieldValue = (List) ReflectUtil.getFieldValue(model, field.getName());
        RelationData currentFieldRelationDataAnnotation = field.getAnnotation(RelationData.class);
        String javaMainFieldName = currentFieldRelationDataAnnotation.mainProperty();
        Mapper childMapper = mapperOf(currentFieldRelationDataAnnotation.baseDOMapperClass());
        // 先把这批子项原来的归属清成 NULL, 再把列表里的子项重新挂上来
        clearRelationReference(childMapper, currentFieldRelationDataAnnotation.baseDOClass(), javaMainFieldName, model.getPk());
        assert currentFieldValue != null;
        for (Object currentItem : currentFieldValue) {
            if (!StringUtils.isBlank(((BaseDO) currentItem).getPk())) {
                ReflectUtil.setFieldValue(currentItem, javaMainFieldName, model.getPk());
                ((BaseDO) currentItem).setUpdated(new Date());
                childMapper.update(currentItem, true);
            } else {
                // 没有主键的子项无法挂到父实体上, 直接跳过(新增子实体走 saveAutomatically)
                continue;
            }
        }
        return model;
    }

    /**
     * 保存实体中的多对多关系(通过中间表连接的, 并且关联数据记录在中间表的).
     * <p>
     * 先删掉该父实体在中间表上的全部记录, 再按当前列表重建.
     *
     * @param model 主实体
     * @param field 需要保存的字段
     * @return 保存后的主实体
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    default T saveManyToManyRelation(T model, Field field) {
        String javaMainFieldName, javaTargetFieldName;
        RelationData currentFieldRelationDataAnnotation = field.getAnnotation(RelationData.class);
        Mapper relationMapper = mapperOf(currentFieldRelationDataAnnotation.relationDOMapperClass());
        String relationTableName = TableInfoFactory.ofEntityClass(currentFieldRelationDataAnnotation.relationDOClass()).getTableName();
        javaMainFieldName = currentFieldRelationDataAnnotation.mainProperty();
        javaTargetFieldName = currentFieldRelationDataAnnotation.foreignProperty();
        // 与 saveManyToManyDeep 一致: 中间表按物理删除处理
        relationMapper.deleteRelationRows(relationTableName, column(javaMainFieldName), List.of(model.getPk()));
        Field relationDataField;
        try {
            relationDataField = ReflectUtil.getRelationDataField(Class.forName(((ParameterizedType) field.getGenericType()).getActualTypeArguments()[0].getTypeName()), currentFieldRelationDataAnnotation.relationDOClass());
        } catch (ClassNotFoundException e) {
            throw new ServiceException("无法解析关系属性 " + field.getName() + " 的元素类型");
        }
        List currentFieldValue = (List) ReflectUtil.getFieldValue(model, field.getName());
        Object currentRelationDO;
        assert currentFieldValue != null;
        for (Object currentRelationListItem : currentFieldValue) {
            if (relationDataField != null) {
                currentRelationDO = ReflectUtil.getFieldValue(currentRelationListItem, relationDataField.getName());
            } else {
                try {
                    currentRelationDO = currentFieldRelationDataAnnotation.relationDOClass().getDeclaredConstructor().newInstance();
                } catch (ReflectiveOperationException e) {
                    throw new ServiceException("多对多关系数据初始化失败: " + currentFieldRelationDataAnnotation.relationDOClass().getName());
                }
            }
            assert currentRelationDO != null;
            ((BaseDO) currentRelationDO).setPk(UUID.randomUUID().toString());
            ReflectUtil.setFieldValue(currentRelationDO, javaMainFieldName, model.getPk());
            ReflectUtil.setFieldValue(currentRelationDO, javaTargetFieldName, ((BaseDO) currentRelationListItem).getPk());
            ((BaseDO) currentRelationDO).setCreated(new Date());
            ((BaseDO) currentRelationDO).setUpdated(new Date());
            relationMapper.insert(currentRelationDO);
            ((BaseDO) currentRelationDO).setPk(null);
        }
        return model;
    }

    /**
     * 递归保存一个关系属性, 并继续往下保存子实体自己的关系数据.
     * <p>
     * 是否处理某个关系由 {@code respectPresent} 决定: 已存在的实体只处理
     * {@code _present} 里声明过的关系, 没声明的一律忽略; 新增的实体全部处理.
     * 值本身为 null 一律不动, 空列表表示清空.
     * <p>
     * 不再用对象引用去重: 关系展开已经完全由 {@code _present} 决定, 前端回传的
     * 对象图天然收敛; 这里只保留一个深度上限, 防止异常深的请求打爆栈.
     *
     * @param model          父实体
     * @param field          关系属性
     * @param respectPresent 是否只看 {@code _present} 声明过的属性(已存在的实体为 true)
     * @param depth          当前层数
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    default void saveRelationDeep(Object model, Field field, boolean respectPresent, int depth) {
        if (model == null || depth > ProjectConstant.MAX_RELATION_DEPTH) {
            return;
        }
        if (respectPresent && !hasPresent(model, field.getName())) {
            return;
        }
        RelationData annotation = field.getAnnotation(RelationData.class);
        Object value = ReflectUtil.getFieldValue(model, field.getName());
        if (annotation == null) {
            return;
        }
        if (value == null) {
            // 一对一且外键在主表(如 ClazzModel.adviser): 更新时把关系属性写进 _present 再传 null,
            // 语义是"解除关系", 直接把本表那一列置空。
            // 只在 respectPresent 为 true(已存在的实体)时生效: 新增路径 value 本来就是空, 不需要动作。
            // 一对多/多对多传 null 仍按"没提交"处理, 不动数据 —— 它们的解除方式是传空数组。
            if (respectPresent && !annotation.isOneToMany() && !annotation.isManyToMany()
                    && StringUtils.isNotBlank(annotation.foreignProperty())) {
                flushSelf(model, annotation.foreignProperty(), null);
                ReflectUtil.setFieldValue(model, annotation.foreignProperty(), null);
            }
            return;
        }
        List<Object> children = new ArrayList<>();
        if (annotation.isOneToMany() || annotation.isManyToMany()) {
            if (value instanceof List) {
                for (Object child : (List) value) {
                    if (child != null) {
                        children.add(child);
                    }
                }
            }
        } else {
            children.add(value);
        }
        // 落库前先记下"进来时有没有主键": 新增的子实体会被回写主键, 之后就不能再靠 pk 判断了
        List<Boolean> existedBefore = new ArrayList<>(children.size());
        for (Object child : children) {
            existedBefore.add(StringUtils.isNotBlank(pkOf(child)));
        }
        if (annotation.isManyToMany()) {
            saveManyToManyDeep((BaseDO) model, annotation, children);
        } else if (annotation.isOneToMany()) {
            String foreignFieldName = annotation.mainProperty();
            // 传进来的列表就是"这个父实体名下的全部子项", 没列出的会被解除关系。
            // 但"怎么挂上去"要分两种: 子项带了业务列, 就逐条写(外键跟着同一条 UPDATE 走, 没有额外成本);
            // 全部是"只带主键的引用"时, 关系本身没变, 不该把外键重写一遍 —— 直接按差额解绑即可。
            if (isReferenceOnly(children, annotation)) {
                List<String> keepPks = new ArrayList<>(children.size());
                for (Object child : children) {
                    keepPks.add(pkOf(child));
                }
                Set<String> attached = attachedChildPks(annotation, foreignFieldName, ((BaseDO) model).getPk());
                detachOneToManyExcept((BaseDO) model, annotation, keepPks);
                for (Object child : children) {
                    if (attached.contains(pkOf(child))) {
                        // 本来就挂在我名下, 这次也没带要写的列: 不需要访问数据库
                        if (child instanceof BaseDO childDO) {
                            initPresent(childDO);
                        }
                        continue;
                    }
                    // 没挂在我名下(新增的、或从别的父实体挪过来的): 外键必须写
                    persistChild(child, annotation.baseDOClass(), annotation.baseDOMapperClass(),
                            foreignFieldName, (BaseDO) model, false);
                }
            } else {
                detachOneToMany((BaseDO) model, annotation);
                // 全新的子项攒起来一条 SQL 插完, 已有子项逐条重挂外键
                List<Object> fresh = new ArrayList<>();
                for (Object child : children) {
                    if (StringUtils.isBlank(pkOf(child))) {
                        fresh.add(child);
                        continue;
                    }
                    persistChild(child, annotation.baseDOClass(), annotation.baseDOMapperClass(),
                            foreignFieldName, (BaseDO) model, false);
                }
                insertChildrenBatch(fresh, annotation.baseDOClass(), annotation.baseDOMapperClass(),
                        foreignFieldName, ((BaseDO) model).getPk());
            }
        } else {
            if (StringUtils.isNotBlank(annotation.foreignProperty())) {
                // 外键在主表: 先把对方存下来拿到 pk, 再回写自己的外键, 然后把自己刷回库里
                Object child = children.get(0);
                BaseDO persisted = persistChild(child, annotation.baseDOClass(), annotation.baseDOMapperClass(),
                        null, null, false);
                if (persisted != null) {
                    ReflectUtil.setFieldValue(model, annotation.foreignProperty(), persisted.getPk());
                    flushSelf((BaseDO) model, annotation.foreignProperty(), persisted.getPk());
                }
            } else if (StringUtils.isNotBlank(annotation.mainProperty())) {
                for (Object child : children) {
                    // 一对一且外键在子表: 没有主键时先按外键查已有记录, 查到就更新, 查不到才新增
                    persistChild(child, annotation.baseDOClass(), annotation.baseDOMapperClass(),
                            annotation.mainProperty(), (BaseDO) model, true);
                }
            }
        }
        // 继续往下: 子实体自己的关系数据
        for (int i = 0; i < children.size(); i++) {
            Object child = children.get(i);
            boolean directlyExisted = existedBefore.get(i);
            for (Field childField : ReflectUtil.getRelationFields(child)) {
                RelationData childAnnotation = childField.getAnnotation(RelationData.class);
                if (childAnnotation == null || childAnnotation.isRelation()) {
                    continue;
                }
                if (ReflectUtil.getFieldValue(child, childField.getName()) == null) {
                    continue;
                }
                saveRelationDeep(child, childField, directlyExisted, depth + 1);
            }
        }
    }

    /**
     * 保存多对多关系(含无限层): 先清掉该父实体的中间表记录, 再按当前列表重建.
     *
     * @param parent     父实体(已落库)
     * @param annotation 关系注解
     * @param children   关系目标实体列表
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    default void saveManyToManyDeep(BaseDO parent, RelationData annotation, List<Object> children) {
        // 用局部变量握住中间表的 Mapper: persistChild 内部会另取目标表的 Mapper
        Mapper relationMapper = mapperOf(annotation.relationDOMapperClass());
        String relationTableName = TableInfoFactory.ofEntityClass(annotation.relationDOClass()).getTableName();
        // 中间表的删除是物理删除: 关系行没有"软删除后恢复"的语义,
        // 走框架的 deleteByQuery 会在库里留下一批 deleted = 1 的历史行, 只增不减
        relationMapper.deleteRelationRows(relationTableName, column(annotation.mainProperty()), List.of(parent.getPk()));
        if (children.isEmpty()) {
            return;
        }
        Class<?> targetClass = annotation.baseDOClass() == Object.class ? null : annotation.baseDOClass();
        Field relationDataField = ReflectUtil.getRelationDataField(
                children.get(0).getClass(), annotation.relationDOClass());
        Set<String> savedTargetPk = new HashSet<>();
        for (Object child : children) {
            BaseDO target = persistChild(child, targetClass, annotation.baseDOMapperClass(), null, null, false);
            if (target == null || StringUtils.isBlank(target.getPk())) {
                continue;
            }
            // 数据库不再用唯一约束兜底, 同一个目标只挂一次
            if (!savedTargetPk.add(target.getPk())) {
                continue;
            }
            Object relationDO;
            if (relationDataField != null) {
                relationDO = ReflectUtil.getFieldValue(child, relationDataField.getName());
            } else {
                try {
                    relationDO = annotation.relationDOClass().getDeclaredConstructor().newInstance();
                } catch (ReflectiveOperationException e) {
                    throw new ServiceException("多对多关系数据初始化失败: " + annotation.relationDOClass().getName());
                }
            }
            if (relationDO == null) {
                // 只传 pk 的引用场景不带关系描述数据, 这里自己造一条中间表记录
                try {
                    relationDO = annotation.relationDOClass().getDeclaredConstructor().newInstance();
                } catch (ReflectiveOperationException e) {
                    throw new ServiceException("多对多关系数据初始化失败: " + annotation.relationDOClass().getName());
                }
            }
            BaseDO relationBaseDO = (BaseDO) relationDO;
            relationBaseDO.setPk(UUID.randomUUID().toString());
            ReflectUtil.setFieldValue(relationBaseDO, annotation.mainProperty(), parent.getPk());
            ReflectUtil.setFieldValue(relationBaseDO, annotation.foreignProperty(), target.getPk());
            relationBaseDO.setCreated(new Date());
            relationBaseDO.setUpdated(new Date());
            relationMapper.insert(relationBaseDO);
            // 关系数据是临时载体, 用完把主键清掉, 避免下一次被当成已存在记录
            relationBaseDO.setPk(null);
        }
    }

    /**
     * 解除一对多关系: 把子表里指向该父实体的外键清空.
     * <p>
     * 与原来的 saveOneToManyRelation 行为一致——先清空再重挂,
     * 这样"列表里没有的子项"就等于被移出了关系.
     *
     * @param parent     父实体
     * @param annotation 关系注解
     */
    default void detachOneToMany(BaseDO parent, RelationData annotation) {
        String foreignFieldName = annotation.mainProperty();
        if (StringUtils.isBlank(foreignFieldName) || StringUtils.isBlank(parent.getPk())) {
            return;
        }
        Mapper childMapper = mapperOf(annotation.baseDOMapperClass());
        clearRelationReference(childMapper, annotation.baseDOClass(), foreignFieldName, parent.getPk());
    }

    /**
     * 解除一对多关系, 但保留列表里已有的子项
     * <p>
     * 与 {@link #detachOneToMany} 的唯一区别是多一个 {@code keepPks}: 只把"库里挂着、
     * 但本次列表里没有"的子项解绑。用于"整表覆盖"语义下减少无谓的外键重写。
     *
     * @param parent     父实体
     * @param annotation 关系注解
     * @param keepPks    需要保留的子实体主键, 为空时退化成全量解绑
     */
    default void detachOneToManyExcept(BaseDO parent, RelationData annotation, List<String> keepPks) {
        String foreignFieldName = annotation.mainProperty();
        if (StringUtils.isBlank(foreignFieldName) || StringUtils.isBlank(parent.getPk())) {
            return;
        }
        Mapper childMapper = mapperOf(annotation.baseDOMapperClass());
        String tableName = TableInfoFactory.ofEntityClass(annotation.baseDOClass()).getTableName();
        childMapper.clearReferenceExcept(tableName, column(foreignFieldName), parent.getPk(), keepPks);
    }

    /**
     * 这批子项是不是"只表达挂接关系"
     * <p>
     * 判据只有两条: 每个子项都带主键(不是新增), 且都没有在 {@code _present} 里声明要写哪些列。
     * 满足就说明调用方只是在说"这些是我名下的子项" —— 前端顺手多传的字段一律忽略,
     * 关系本身体现为外键, 而外键已经是对的, 再去写一遍纯属浪费。
     * <p>
     * 空列表返回 false: 空列表的语义是"全部解除", 走整批解绑的路径更直接。
     *
     * @param children   本次提交的子项
     * @param annotation 关系注解
     * @return 全部都是纯引用时为 true
     */
    @SuppressWarnings("rawtypes")
    default boolean isReferenceOnly(List<Object> children, RelationData annotation) {
        if (children.isEmpty()) {
            return false;
        }
        for (Object child : children) {
            if (StringUtils.isBlank(pkOf(child))) {
                // 没有主键 = 新增, 必须落库
                return false;
            }
            List<String> present = presentOf(child);
            if (present != null && !present.isEmpty()) {
                // 声明了要写哪些列, 就得老老实实写
                return false;
            }
        }
        return true;
    }

    /**
     * 查出当前挂在这个父实体名下的子实体主键
     * <p>
     * "重挂关系"时用来回答: 列表里这个子项本来就在我名下吗? 已经在的不必再写外键。
     *
     * @param annotation       关系注解
     * @param foreignFieldName 子表里指向父实体的外键属性名
     * @param parentPk         父实体主键
     * @return 子实体主键集合, 参数不全时返回空集合
     */
    default Set<String> attachedChildPks(RelationData annotation, String foreignFieldName, String parentPk) {
        if (StringUtils.isBlank(foreignFieldName) || StringUtils.isBlank(parentPk)) {
            return Collections.emptySet();
        }
        Mapper childMapper = mapperOf(annotation.baseDOMapperClass());
        String tableName = TableInfoFactory.ofEntityClass(annotation.baseDOClass()).getTableName();
        return new HashSet<>(childMapper.selectReferencePks(tableName, column(foreignFieldName), parentPk));
    }

    /**
     * 删除父实体前的收尾: 把子表里指向这批父实体的外键全部清成 SQL NULL.
     * <p>
     * 不这么做的话, 父实体被逻辑删除后, 子实体的外键仍然指着一个查不到的父,
     * 变成既进不了任何班级、也解释不清来源的孤儿行。
     * <p>
     * 处理范围:
     * <ul>
     *     <li>一对多: 外键本来就在子表上(如 {@code test_student.clazz_pk})</li>
     *     <li>一对一且外键在子表(如 {@code test_clazz_info.clazz_pk})</li>
     * </ul>
     * 不处理一对一且外键在主表的(如 {@code test_clazz.adviser_pk}): 那一列长在父实体自己身上,
     * 父实体一旦被删就随行走掉, 不需要动; 也不处理多对多, 那是中间表的事,
     * 由 {@link #clearManyToManyRows} 负责物理删除。
     * <p>
     * 分批执行: 按条件删除时一批可能上千个主键, 塞进一条 IN 会撑爆 SQL 长度。
     *
     * @param parentPks 要删除的父实体主键, 空集合直接返回
     */
    default void clearChildReferences(List<String> parentPks) {
        if (parentPks == null || parentPks.isEmpty()) {
            return;
        }
        for (Field field : ReflectUtil.getFieldList(modelClass())) {
            RelationData annotation = field.getAnnotation(RelationData.class);
            if (annotation == null || annotation.isRelation() || annotation.isManyToMany()) {
                continue;
            }
            String mainProperty = annotation.mainProperty();
            if (annotation.baseDOClass() == Object.class || StringUtils.isBlank(mainProperty)) {
                continue;
            }
            if (!annotation.isOneToMany() && StringUtils.isNotBlank(annotation.foreignProperty())) {
                // 一对一且外键在主表: 那一列在父实体自己身上, 不用处理
                continue;
            }
            String tableName = TableInfoFactory.ofEntityClass(annotation.baseDOClass()).getTableName();
            Mapper childMapper = mapperOf(annotation.baseDOMapperClass());
            for (int i = 0; i < parentPks.size(); i += REFERENCE_BATCH_SIZE) {
                List<String> batch = parentPks.subList(i,
                        Math.min(i + REFERENCE_BATCH_SIZE, parentPks.size()));
                childMapper.clearReferenceBatch(tableName, column(mainProperty), batch);
            }
        }
    }

    /**
     * 物理清掉一批父实体在<b>所有</b>多对多中间表里的关系行.
     * <p>
     * 用于删除父实体时的级联清理: 中间表的行是物理删除的, 没有 {@code deleted} 标记可以留痕,
     * 父实体一旦被删, 这些行就成了永远查不到、也永远清不掉的悬空数据.
     * 所以在删主表之前, 先把它们删干净.
     * <p>
     * 关系表从哪里来: 遍历本实体 Model 上的 {@link RelationData} 注解, 凡是
     * {@code isManyToMany = true} 的属性, 它的 {@code relationDOClass} 就是一张中间表,
     * {@code mainProperty} 就是该表里记录"父实体主键"的那一列.
     * <p>
     * 一对多的关系不在这里处理: 那种关系的外键直接写在子表的业务行上,
     * 删父实体不该连带删子实体, 由业务自己决定.
     *
     * @param parentPks 要清理的父实体主键, 空集合直接返回
     */
    default void clearManyToManyRows(List<String> parentPks) {
        if (parentPks == null || parentPks.isEmpty()) {
            return;
        }
        for (Field field : ReflectUtil.getFieldList(modelClass())) {
            RelationData annotation = field.getAnnotation(RelationData.class);
            if (annotation == null || annotation.isRelation() || !annotation.isManyToMany()) {
                continue;
            }
            Class<?> relationDOClass = annotation.relationDOClass();
            String mainProperty = annotation.mainProperty();
            if (relationDOClass == Object.class || StringUtils.isBlank(mainProperty)) {
                // 注解没配中间表, 不可能是多对多, 跳过
                continue;
            }
            String tableName = TableInfoFactory.ofEntityClass(relationDOClass).getTableName();
            Mapper relationMapper = mapperOf(annotation.relationDOMapperClass());
            relationMapper.deleteRelationRows(tableName, column(mainProperty), parentPks);
        }
    }

    /**
     * 把子表里指向某个父实体的外键清成 SQL NULL.
     * <p>
     * 不用"空实体 + ignoreNulls"的方式: {@code ignoreNulls = true} 会把要清空的这一列
     * 一起跳过, 拼出 {@code UPDATE ... SET WHERE ...} 这种非法语句;
     * 改成 {@code false} 又会把实体里所有 null 字段一并写入, 整行数据被清空。
     * 所以这里显式 SET 该列为 NULL。
     *
     * @param childMapper  子表 mapper(由调用方传入, 避免方法内部再取一次)
     * @param doClass      子表对应的 DO 类型
     * @param foreignField 外键属性名(驼峰)
     * @param parentPk     父实体主键
     */
    default void clearRelationReference(Mapper childMapper, Class<?> doClass, String foreignField, String parentPk) {
        TableInfo tableInfo = TableInfoFactory.ofEntityClass(doClass);
        childMapper.clearReference(tableInfo.getTableName(), column(foreignField), parentPk);
    }

    /**
     * 把关系外键写回主表自己那一行.
     * <p>
     * 一对一(外键挂在主表上)的时候, 子实体要先存下来才能拿到 pk,
     * 这时主表行已经落库了, 得再写一次把外键补上. 只写这一列, 不碰主表其余字段.
     *
     * @param model            主实体(Model 或 DO)
     * @param foreignFieldName 外键属性名(驼峰)
     * @param foreignPk        外键值
     */
    default void flushSelf(Object model, String foreignFieldName, String foreignPk) {
        if (!(model instanceof BaseDO)) {
            return;
        }
        RelationData annotation = model.getClass().getAnnotation(RelationData.class);
        if (annotation == null || annotation.baseDOClass() == Object.class) {
            return;
        }
        BaseDO rawModel = toDO(model, annotation.baseDOClass());
        if (rawModel == null || StringUtils.isBlank(rawModel.getPk())) {
            return;
        }
        Mapper parentMapper = mapperOf(annotation.baseDOMapperClass());
        String tableName = TableInfoFactory.ofEntityClass(annotation.baseDOClass()).getTableName();
        Map<String, Object> values = new LinkedHashMap<>();
        values.put(column(foreignFieldName), foreignPk);
        parentMapper.updateColumns(tableName, toItems(values), rawModel.getPk());
    }

    /**
     * 批量插入一批"全新"的子实体(没有任何一个带主键).
     * <p>
     * 一条多值 {@code INSERT} 顶掉 N 次往返, 主键仍在应用侧生成, 不依赖回填。
     * 语义与 {@link #persistChild} 的新增分支保持一致:
     * <ul>
     *     <li>忽略 {@code _present}, 按提交值全列写(与 {@code BaseMapper.insert} 忽略 null 一致)</li>
     *     <li>外键由关系本身决定, 覆盖客户端传入的值</li>
     *     <li>{@code created}/{@code updated} 由后端生成; {@code deleted} 走数据库默认值</li>
     * </ul>
     * MySQL 的多值 INSERT 只有一份列清单, 所以按"实际带了哪些列"分组, 每组一条语句。
     * 同结构的子项(通常就是全部)只会产生一条 SQL。
     *
     * @param children          待插入的子实体, 必须都不带主键
     * @param baseDOClass       子实体对应的 DO 类
     * @param baseDOMapperClass 子实体的 Mapper
     * @param foreignFieldName  指向父实体的外键属性名(可为空)
     * @param parentPk          父实体主键(可为空)
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    default void insertChildrenBatch(List<Object> children, Class baseDOClass, Class baseDOMapperClass,
                                     String foreignFieldName, String parentPk) {
        if (children == null || children.isEmpty()) {
            return;
        }
        Mapper childMapper = mapperOf(baseDOMapperClass);
        String tableName = TableInfoFactory.ofEntityClass(baseDOClass).getTableName();
        List<String> baseColumns = columnsOf(baseDOClass);
        // 按列签名分组: 键是"这一组要写哪些列", 值是该组的行数据
        Map<String, List<String>> groupColumns = new LinkedHashMap<>();
        Map<String, List<List<Object>>> groupRows = new LinkedHashMap<>();
        List<BaseDO> targets = new ArrayList<>(children.size());
        for (Object child : children) {
            BaseDO target;
            try {
                target = toDO(child, baseDOClass);
            } catch (Exception e) {
                throw new ServiceException("子实体转换失败: " + baseDOClass.getName() + " " + e.getMessage());
            }
            if (target == null) {
                targets.add(null);
                continue;
            }
            String pk = UUID.randomUUID().toString();
            Date now = new Date();
            target.setPk(pk);
            target.setCreated(now);
            target.setUpdated(now);
            if (StringUtils.isNotBlank(foreignFieldName) && StringUtils.isNotBlank(parentPk)) {
                ReflectUtil.setFieldValue(target, foreignFieldName, parentPk);
            }
            Map<String, Object> values = new LinkedHashMap<>();
            values.put(column(ProjectConstant.PRIMARY_KEY_FIELD_NAME), pk);
            values.put(column("created"), now);
            values.put(column("updated"), now);
            for (String name : baseColumns) {
                Object value = readProperty(target, name);
                if (value != null) {
                    values.put(column(name), value);
                }
            }
            if (StringUtils.isNotBlank(foreignFieldName) && StringUtils.isNotBlank(parentPk)) {
                values.put(column(foreignFieldName), parentPk);
            }
            String signature = String.join("|", values.keySet());
            groupColumns.computeIfAbsent(signature, k -> new ArrayList<>(values.keySet()));
            groupRows.computeIfAbsent(signature, k -> new ArrayList<>()).add(new ArrayList<>(values.values()));
            targets.add(target);
        }
        for (Map.Entry<String, List<List<Object>>> entry : groupRows.entrySet()) {
            childMapper.insertBatchRows(tableName, groupColumns.get(entry.getKey()), entry.getValue());
        }
        // 主键回写给调用方持有的对象: 前端和后继递归都要用
        for (int i = 0; i < children.size(); i++) {
            Object child = children.get(i);
            BaseDO target = targets.get(i);
            if (target == null) {
                continue;
            }
            try {
                ReflectUtil.setFieldValue(child, ProjectConstant.PRIMARY_KEY_FIELD_NAME, target.getPk());
            } catch (Exception ignored) {
                // 源对象没有 pk 属性时忽略
            }
            if (child instanceof BaseDO childDO) {
                childDO.setUpdated(target.getUpdated());
                initPresent(childDO);
            }
        }
    }

    /**
     * 落库单个子实体.
     * <p>
     * 没有主键就是强制新增(主键由后端生成), 有主键就是更新: 只写 {@code _present} 声明过的列,
     * 记录必须存在(500004).
     * <p>
     * 子实体这里比主表宽松: 客户端带了主键却没声明 {@code _present}, 视为"只是引用这条记录",
     * 业务列一律不写 —— 前端多传的字段直接忽略, 不报错. 主表更新缺 {@code _present}
     * 仍然报 500005, 两者不是一套规则.
     * <p>
     * {@code lookupExisting} 用于"一对一且外键在子表"的场景: 没有主键时先按外键查一下,
     * 查到就把传入的值写到那条已有记录上(此时 {@code _present} 为 null 表示清空所有可写列),
     * 查不到才新增一条.
     *
     * @param source            子实体(Model 或 DO)
     * @param baseDOClass       子实体对应的 DO 类
     * @param baseDOMapperClass 子实体的 Mapper
     * @param foreignFieldName  需要回写的父实体外键属性(可为空)
     * @param parent            父实体(可为空)
     * @param lookupExisting    无主键时是否先按外键查已有记录
     * @return 落库后的 DO 对象(含主键)
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    default BaseDO persistChild(Object source, Class baseDOClass, Class baseDOMapperClass,
                                String foreignFieldName, BaseDO parent,
                                boolean lookupExisting) {
        if (source == null || baseDOClass == null || baseDOMapperClass == null) {
            return null;
        }
        BaseDO targetDO;
        try {
            targetDO = toDO(source, baseDOClass);
        } catch (Exception e) {
            throw new ServiceException("子实体转换失败: " + baseDOClass.getName() + " " + e.getMessage());
        }
        if (targetDO == null) {
            return null;
        }
        Mapper childMapper = mapperOf(baseDOMapperClass);
        String tableName = TableInfoFactory.ofEntityClass(baseDOClass).getTableName();
        String sourcePk = targetDO.getPk();
        boolean sourceHadPk = StringUtils.isNotBlank(sourcePk);
        String pk = sourcePk;
        boolean isNew = !sourceHadPk;
        if (isNew && lookupExisting && StringUtils.isNotBlank(foreignFieldName) && parent != null) {
            Object existing = childMapper.selectOneByQuery(
                    QueryWrapper.create().eq(column(foreignFieldName), parent.getPk()));
            if (existing instanceof BaseDO existingDO && StringUtils.isNotBlank(existingDO.getPk())) {
                pk = existingDO.getPk();
                targetDO.setPk(pk);
                isNew = false;
            }
        }
        if (isNew) {
            pk = UUID.randomUUID().toString();
            targetDO.setPk(pk);
            targetDO.setCreated(new Date());
            targetDO.setUpdated(new Date());
            if (StringUtils.isNotBlank(foreignFieldName) && parent != null) {
                ReflectUtil.setFieldValue(targetDO, foreignFieldName, parent.getPk());
            }
            childMapper.insert(targetDO);
        } else {
            List<String> present = presentOf(source);
            Map<String, Object> values;
            if (sourceHadPk && (present == null || present.isEmpty())) {
                // 客户端只给了主键: 没声明 _present 就不写任何业务列, 前端多传的字段一并忽略
                values = new LinkedHashMap<>();
            } else {
                // present 为 null 且不属于"只给主键"的情况(一对一传空对象): 语义是清空所有可写列
                values = columnsToWrite(source, baseDOClass, present);
            }
            if (StringUtils.isNotBlank(foreignFieldName) && parent != null) {
                // 外键由关系本身决定, 不受子实体 _present 影响
                values.put(column(foreignFieldName), parent.getPk());
            }
            if (values.isEmpty()) {
                // 没有任何列要写(多对多的"只传 pk 的引用"): 只能单独查一次确认记录还在
                if (childMapper.selectOneById(pk) == null) {
                    throw new ServiceException(500004,
                            "子实体 " + pk + " 在 " + tableName + " 中不存在, 无法挂接");
                }
            } else if (childMapper.updateColumns(tableName, toItems(values), pk) == 0) {
                // 更新不到行 = 记录不存在或已被逻辑删除, 等价于原来那次 selectOneById 校验,
                // 但省掉一次往返。这里依赖 MySQL 默认的"匹配行数"语义(useAffectedRows=false):
                // 列值没变也算命中, 不会把"值相同"误判成"记录不存在"。
                throw new ServiceException(500004,
                        "子实体 " + pk + " 在 " + tableName + " 中不存在, 无法更新");
            } else {
                targetDO.setUpdated(new Date());
            }
        }
        // 主键回写给调用方持有的对象, 前端和后继逻辑都能拿到
        try {
            ReflectUtil.setFieldValue(source, ProjectConstant.PRIMARY_KEY_FIELD_NAME, pk);
        } catch (Exception ignored) {
            // 源对象没有 pk 属性时忽略
        }
        if (source instanceof BaseDO sourceDO) {
            sourceDO.setUpdated(targetDO.getUpdated());
            // 返回给前端的数据也带上 _present, 和查询路径保持一致
            initPresent(sourceDO);
        }
        return targetDO;
    }

    /**
     * 关系装载时的取数入口, 默认就是查一次自己这张表.
     * <p>
     * 子类覆写它可以定制"作为子实体出现"时的行为, 上下文里带着
     * 父实体类型、关系字段名和本次涉及的键集合。
     *
     * @param condition 由关系注解推导出的查询条件
     * @param context   这次装载的调用现场
     * @return 子实体列表
     */
    @SuppressWarnings("unchecked")
    default List<T> listForRelationLoad(QueryWrapper condition, RelationLoadContext context) {
        Mapper m = mainMapper();
        List<T> result = new ArrayList<>();
        for (Object row : m.selectListByQuery(condition)) {
            // 统一转成 Model 类型, 让覆写者可以直接拿到业务模型设置派生字段
            result.add((T) toDeclaredType(row, modelClass()));
        }
        return result;
    }

    /**
     * 按注解取目标实体的 service.
     *
     * @param annotation 关系注解
     * @return service 实例, 注解没指定时返回 null
     */
    default ModelService<?> resolveService(RelationData annotation) {
        Class<? extends ModelService> serviceClass = annotation.baseServiceClass();
        if (serviceClass == ModelService.class) {
            return null;
        }
        ModelService<?> service = applicationContext().getBean(serviceClass);
        Class<?> serviceDO = service.getBaseDOClass();
        if (serviceDO != null && !serviceDO.equals(annotation.baseDOClass())) {
            throw new IllegalStateException("关系注解配置不一致: service " + serviceClass.getSimpleName()
                    + " 管辖 " + serviceDO.getSimpleName()
                    + ", 但注解声明的 baseDOClass 是 " + annotation.baseDOClass().getSimpleName());
        }
        return service;
    }

    /**
     * 关系装载的统一取数入口.
     * <p>
     * 注解里指定了 service 就走 service 的 {@link ModelService#listForRelationLoad},
     * 交给业务层决定怎么查; 没指定则保持原样, 直接调 mapper。
     *
     * @param query      查询条件
     * @param annotation 关系注解
     * @param models     父实体列表
     * @param field      关系属性
     * @param keys       本次实际查询的键集合
     * @return 目标实体列表
     */
    @SuppressWarnings("rawtypes")
    default List queryRelationTargets(QueryWrapper query, RelationData annotation,
                                      List<?> models, Field field, List<String> keys) {
        ModelService<?> service = resolveService(annotation);
        if (service != null) {
            Class<?> parentType = models.isEmpty() ? null : models.get(0).getClass();
            return service.listForRelationLoad(query, new RelationLoadContext(parentType, field.getName(), keys));
        }
        Mapper targetMapper = mapperOf(annotation.baseDOMapperClass());
        return targetMapper.selectListByQuery(query);
    }

    /**
     * 灌入关系描述数据.
     *
     * @param field             主实体中的关系数据属性
     * @param relationDataField 子实体中存储关系描述数据的属性
     * @param realSlaveDOClass  真实的关系实体类型(包含关系描述数据的 Model 类)
     * @param relationResults   数据库中查询出来的关系表数据结果
     * @param resultFromDB      数据库中查询出来的真正的子实体列表
     * @return 已经灌完关系数据的实体列表
     */
    default Object fillRelationData(Field field, Field relationDataField, Class realSlaveDOClass, List relationResults, List resultFromDB) {
        List<Object> resultListContainsRelation = new ArrayList<>();
        RelationData fieldRelationDataAnnotation = field.getAnnotation(RelationData.class);
        String javaTargetFieldName = fieldRelationDataAnnotation.foreignProperty();

        for (Object relationResult : relationResults) {
            for (Object sourceResult : resultFromDB) {
                if (Objects.requireNonNull(ReflectUtil.getFieldValue(sourceResult, ProjectConstant.PRIMARY_KEY_FIELD_NAME)).equals(ReflectUtil.getFieldValue(relationResult, javaTargetFieldName))) {
                    Object relationTarget = ReflectUtil.cloneObj(sourceResult, realSlaveDOClass);
                    ReflectUtil.setFieldValue(relationResult, ProjectConstant.PRIMARY_KEY_FIELD_NAME, null);
                    ReflectUtil.setFieldValue(relationTarget, relationDataField.getName(), relationResult);
                    resultListContainsRelation.add(relationTarget);
                }
            }
        }
        return resultListContainsRelation;
    }

    /**
     * 自定义取数据的方法, 在挂完关系之后执行, 用来满足自定义数据结构的需求.
     * <p>
     * 默认什么都不做, 直接返回原对象. 想要的子类覆写它即可, 比如给列表里的每个实体
     * 补一个"是否被当前用户收藏"的标记.
     *
     * @param model     已经查询到的实体(关系已挂好)
     * @param relations 请求里的关系字符串
     * @return 自定义实体
     */
    default T afterGetModel(T model, String relations) {
        return model;
    }

    /**
     * 取带分页、带关系的列表.
     * <p>
     * 整页一次性装载: 每层只发固定条数的 SQL, 不再一页发 N 次查询.
     *
     * @param page      带分页信息的主表列表
     * @param relations 关系数据
     * @return 带关系的实体列表
     */
    default PageResult<T> listAutomaticallyWithRelations(PageResult<T> page, String relations) {
        if (page == null || page.getList() == null || page.getList().isEmpty() || StringUtils.isBlank(relations)) {
            return page;
        }
        RelationSpec spec = RelationSpec.parse(relations);
        if (spec.isEmpty()) {
            return page;
        }
        loadRelations(page.getList(), spec.roots());
        List<T> resultWithRelations = new ArrayList<>();
        for (T item : page.getList()) {
            resultWithRelations.add(afterGetModel(item, relations));
        }
        page.setList(resultWithRelations);
        return page;
    }
}