package com.redmount.template.core;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.google.common.base.CaseFormat;
import com.mybatisflex.annotation.Column;
import com.mybatisflex.core.paginate.Page;
import com.mybatisflex.core.row.Db;
import com.mybatisflex.core.query.QueryWrapper;
import com.mybatisflex.core.table.TableInfo;
import com.mybatisflex.core.table.TableInfoFactory;
import com.redmount.template.core.annotation.RelationData;
import com.redmount.template.core.annotation.RelationedEntity;
import com.redmount.template.core.annotation.Validate;
import com.redmount.template.core.exception.ServiceException;
import com.redmount.template.system.model.SysServiceException;
import com.redmount.template.util.NameUtil;
import com.redmount.template.util.ReflectUtil;
import io.swagger.v3.oas.annotations.media.Schema;
import org.apache.commons.lang3.StringUtils;
import org.apache.ibatis.exceptions.TooManyResultsException;
import org.apache.ibatis.session.SqlSession;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.Field;
import java.lang.reflect.ParameterizedType;
import java.util.*;

public abstract class AbstractModelService<T extends BaseDO> implements ModelService<T> {

    private Mapper mapper;

    @Autowired
    private SqlSession sqlSession;

    /**
     * 用于按类型取关系目标实体的 service
     */
    @Autowired
    private ApplicationContext applicationContext;

    /**
     * 当前泛型真实类型的Class
     */
    private Class<T> modelClass;
    private RelationData modelAnnotation;
    private Class modelBaseDOClass;

    public AbstractModelService() {
        ParameterizedType pt = (ParameterizedType) this.getClass().getGenericSuperclass();
        modelClass = (Class<T>) pt.getActualTypeArguments()[0];
        if (modelClass.isAnnotationPresent(RelationData.class)) {
            modelBaseDOClass = modelClass.getAnnotation(RelationData.class).baseDOClass();
            modelAnnotation = modelClass.getAnnotation(RelationData.class);
        } else {
            throw new RuntimeException(modelClass.getName() + "没有RelationData注解,不能使用ModeService");
        }
        // 实体必须显式标记, 否则 equals 会退回 Lombok 默认的"逐字段比较",
        // 与 BaseDO 定下的"主键相同即同一实体"不一致, 启动时直接拦下
        if (!modelClass.isAnnotationPresent(RelationedEntity.class)) {
            throw new RuntimeException(modelClass.getName() + "没有@RelationedEntity注解,不能使用ModelService");
        }
        if (!modelBaseDOClass.isAnnotationPresent(RelationedEntity.class)) {
            throw new RuntimeException(modelBaseDOClass.getName() + "没有@RelationedEntity注解,不能使用ModelService");
        }
    }

    /**
     * 取单个实体
     *
     * @param pk        单个实体pk
     * @param relations 关系数据
     * @return 带关系数据的单个实体
     * 此方法以TestClazzModel作为说明.
     */
    @Override
    public T getAutomatically(String pk, String relations) {
        if (StringUtils.isBlank(pk)) {
            return null;
        }
        mapper = initMainMapper();
        if (mapper == null) {
            throw new RuntimeException(modelClass.getName() + "没有RelationData注解");
        }
        Object baseResult = mapper.selectOneById(pk);
        if (baseResult == null) {
            return null;
        }
        T model = ReflectUtil.cloneObj(baseResult, modelClass);
        initPresent(model);
        if (StringUtils.isBlank(relations)) {
            return model;
        }
        return getAutomaticallyWithModel(model, relations);
    }

    /**
     * 给单个实体挂关系
     *
     * @param model     原始实体
     * @param relations 关系数据
     * @return 已经挂上关系的实体模型
     */
    @Override
    public T getAutomaticallyWithModel(T model, String relations) {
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
    private void loadRelations(List<?> models, Collection<RelationSpec.Node> nodes) {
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
     * 批量装载一对多关系: 子表按 mainProperty 一次 IN 查出, 再按外键分发到各父实体
     *
     * @param models    父实体列表
     * @param field     关系属性
     * @param annotation 关系注解
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private void loadOneToManyRelationBatch(List<?> models, Field field, RelationData annotation) {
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
    private void loadOneToOneRelationBatch(List<?> models, Field field, RelationData annotation) {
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
    private void loadManyToManyRelationBatch(List<?> models, Field field, RelationData annotation) {
        Class<?> elementType = getDeclaredElementType(field);
        String mainFieldName = annotation.mainProperty();
        String targetFieldName = annotation.foreignProperty();
        List<String> parentPks = collectPks(models);
        Map<String, List<Object>> relationsByParent = new HashMap<>();
        Set<String> targetPks = new LinkedHashSet<>();
        if (!parentPks.isEmpty()) {
            mapper = initMapperByMapperClass(annotation.relationDOMapperClass());
            QueryWrapper query = QueryWrapper.create();
            query.in(column(mainFieldName), parentPks);
            List relations = mapper.selectListByQuery(query);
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
     * 收集一批实体的主键(去重, 保持顺序)
     *
     * @param models 实体列表
     * @return 主键列表, 没有主键的实体被忽略
     */
    private List<String> collectPks(List<?> models) {
        Set<String> pks = new LinkedHashSet<>();
        for (Object model : models) {
            String pk = ((BaseDO) model).getPk();
            if (StringUtils.isNotBlank(pk)) {
                pks.add(pk);
            }
        }
        return new ArrayList<>(pks);
    }

    /**
     * 关系装载出来的可能是 DO, 而属性声明的是 Model 类型,
     * 只有转成 Model 才能在它上面继续带更下一层的关系.
     *
     * @param value        数据库装载出来的对象
     * @param declaredType 属性声明的类型
     * @return 属性声明类型的实例
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private Object toDeclaredType(Object value, Class<?> declaredType) {
        if (declaredType == null || declaredType.isInstance(value)) {
            initPresent(value);
            return value;
        }
        Object converted = ReflectUtil.cloneObj(value, (Class) declaredType);
        Object result = converted == null ? value : converted;
        initPresent(result);
        return result;
    }

    /**
     * 初始化实体的 {@code _present}: 这次从数据库里真实取出来的列.
     * <p>
     * 读取统一走 {@code select *}, 所以 DO 上的列都算取出来了; Model 自己加的、
     * 不对应数据库列的属性(比如 {@code studentsCount})不算.
     * <p>
     * 已经初始化过的实体不再覆盖: 关系装载时会在列的基础上继续追加关系属性名.
     *
     * @param model 实体
     */
    private void initPresent(Object model) {
        if (!(model instanceof BaseDO entity) || entity.getPresent() != null) {
            return;
        }
        entity.setPresent(new ArrayList<>(columnsOf(entity.getClass())));
    }

    /**
     * 把关系属性名记进一个实体的 {@code _present}.
     * <p>
     * 关系查过但是空的(比如这个班没有班主任)也要记: "查过, 是空"和"压根没查"是两件事,
     * 前者回写时可以表示"置空", 后者只是"没动".
     *
     * @param model     实体
     * @param fieldName 关系属性名
     */
    private void markPresent(Object model, String fieldName) {
        if (!(model instanceof BaseDO entity)) {
            return;
        }
        List<String> present = entity.getPresent();
        if (present == null) {
            present = new ArrayList<>(columnsOf(entity.getClass()));
            entity.setPresent(present);
        }
        if (!present.contains(fieldName)) {
            present.add(fieldName);
        }
    }

    /**
     * 批量把关系属性名记进实体的 {@code _present}
     *
     * @param models    实体列表
     * @param fieldName 关系属性名
     */
    private void markPresent(List<?> models, String fieldName) {
        if (models == null) {
            return;
        }
        for (Object model : models) {
            markPresent(model, fieldName);
        }
    }

    /**
     * 取实体对应的数据库列(属性名).
     * <p>
     * 排除三类:
     * <ul>
     *     <li>静态/瞬态属性(由 {@code ReflectUtil.getFieldList} 过滤)</li>
     *     <li>{@code @Column(ignore = true)} 的属性, 比如 {@code present} 自己</li>
     *     <li>{@code @JsonIgnore} 的属性, 比如 created/updated——确实查了, 但输出里看不见,
     *         列进去只会让前端困惑</li>
     *     <li>{@code @JsonProperty(access = WRITE_ONLY)} 的属性, 比如 {@code adviserPk}——
     *         只用来写, 输出里由 {@code adviser} 关系代替</li>
     * </ul>
     *
     * @param clazz Model 或 DO 的类型
     * @return 列属性名, pk 在最前面
     */
    private List<String> columnsOf(Class<?> clazz) {
        Class<?> doClass = clazz;
        RelationData annotation = clazz.getAnnotation(RelationData.class);
        if (annotation != null) {
            doClass = annotation.baseDOClass();
        }
        List<String> names = new ArrayList<>();
        List<Field> fields = ReflectUtil.getFieldList(doClass);
        if (fields == null) {
            return names;
        }
        for (Field field : fields) {
            Column column = field.getAnnotation(Column.class);
            if (column != null && column.ignore()) {
                continue;
            }
            // 系统字段不进 _present: 它们由后端维护, 客户端指定也不生效
            if (ProjectConstant.SYSTEM_FIELDS.contains(field.getName())) {
                continue;
            }
            if (field.isAnnotationPresent(JsonIgnore.class)) {
                continue;
            }
            JsonProperty jsonProperty = field.getAnnotation(JsonProperty.class);
            if (jsonProperty != null && jsonProperty.access() == JsonProperty.Access.WRITE_ONLY) {
                continue;
            }
            if (!names.contains(field.getName())) {
                names.add(field.getName());
            }
        }
        return names;
    }

    /**
     * 取属性声明的泛型实际类型, 非泛型属性返回属性类型本身
     */
    private Class<?> getDeclaredElementType(Field field) {
        if (field.getGenericType() instanceof ParameterizedType parameterizedType) {
            java.lang.reflect.Type argument = parameterizedType.getActualTypeArguments()[0];
            if (argument instanceof Class<?> clazz) {
                return clazz;
            }
        }
        return field.getType();
    }

    /**
     * 在整个继承链上找带 {@link RelationData} 注解的属性
     *
     * @param clazz     实体类型
     * @param fieldName 属性名
     * @return 关系属性, 找不到返回 null
     */
    private Field getRelationField(Class<?> clazz, String fieldName) {
        for (Class<?> current = clazz; current != null && current != Object.class; current = current.getSuperclass()) {
            try {
                Field field = current.getDeclaredField(fieldName);
                RelationData annotation = field.getAnnotation(RelationData.class);
                // isRelation 是"关系描述数据"容器, 由多对多装载时自动灌入, 不作为关系去查
                if (annotation != null && !annotation.isRelation()) {
                    return field;
                }
                return null;
            } catch (NoSuchFieldException ignored) {
                // 继续往父类找
            }
        }
        return null;
    }

    /**
     * 取带关系的列表
     *
     * @param page      带分页信息的主表列表
     * @param relations 关系数据
     * @return 带关系的实体列表
     */
    @Override
    public PageResult<T> listAutomaticallyWithRelations(PageResult<T> page, String relations) {
        if (page == null || page.getList() == null || page.getList().isEmpty() || StringUtils.isBlank(relations)) {
            return page;
        }
        RelationSpec spec = RelationSpec.parse(relations);
        if (spec.isEmpty()) {
            return page;
        }
        // 整页一次性装载: 每层只发固定条数的 SQL, 不再一页发 N 页查询
        loadRelations(page.getList(), spec.roots());
        List<T> resultWithRelations = new ArrayList<>();
        for (T item : page.getList()) {
            resultWithRelations.add(afterGetModel(item, relations));
        }
        page.setList(resultWithRelations);
        return page;
    }

    /**
     * 取符合条件的实体列表(不带关系)
     *
     * @param keywords  关键字
     * @param condition 条件
     * @param orderBy   排序
     * @return 带排序和条件的数据实体列表
     */
    @Override
    public PageResult<T> listAutomaticallyWithoutRelations(String keywords, String condition, String orderBy, int page, int size) {
        page = normalizePage(page);
        size = normalizeSize(size);
        mapper = (Mapper) sqlSession.getMapper(modelAnnotation.baseDOMapperClass());
        QueryWrapper query = QueryWrapper.create();
        List<Field> fields = ReflectUtil.getKeywordsFields(modelClass);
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
        Page<Object> resultPage = mapper.paginate(page, size, query);
        return PageResult.of(resultPage).map(item -> {
            T model = (T) ReflectUtil.cloneObj(item, modelClass);
            initPresent(model);
            return model;
        });
    }

    /**
     * 自动保存
     * <p>
     * 写入范围以实体的 {@code _present} 为准:
     * <ul>
     *     <li>主键为空: 强制新增(主键由后端生成), 所有列按提交值写入, 未提交的列写 null, 忽略 {@code _present}</li>
     *     <li>主键非空: 按主键更新, 只写 {@code _present} 里声明过的列;
     *         列被声明但值为 null 时就是写 null;
     *         记录不存在抛 500004, 没给 {@code _present} 抛 500005</li>
     * </ul>
     * 关系数据: 新增时全部处理; 更新时只看 {@code _present} 里出现过的关系名,
     * 值为 null 表示不动, 空列表表示清空, 有值则整体重挂.
     *
     * @param model         需要保存的数据, 带关系数据的一起保存
     * @param forceSaveNull 已废弃: 写入范围统一由 {@code _present} 决定, 保留参数仅为兼容接口
     * @return 保存之后的结果
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public T saveAutomatically(T model, boolean forceSaveNull) {
        validateModelToSave(model);
        if (!beforeSaveModel(model)) {
            return model;
        }
        mapper = initMainMapper();
        boolean isNew = StringUtils.isBlank(model.getPk());
        if (isNew) {
            model.setPk(UUID.randomUUID().toString());
            model.setCreated(new Date());
            model.setUpdated(new Date());
            mapper.insert(model);
        } else {
            updateByPresent(model);
        }
        List<Field> relationFields = ReflectUtil.getRelationFields(model);
        for (Field currentField : relationFields) {
            if (ReflectUtil.getFieldValue(model, currentField.getName()) == null) {
                continue;
            }
            RelationData currentFieldRelationDataAnnotation = currentField.getAnnotation(RelationData.class);
            if (currentFieldRelationDataAnnotation == null || currentFieldRelationDataAnnotation.isRelation()) {
                continue;
            }
            // 更新时只处理 _present 里声明过的关系, 新增时全部处理
            if (!isNew && !hasPresent(model, currentField.getName())) {
                continue;
            }
            saveRelationDeep(model, currentField, !isNew, 0);
        }
        mapper = initMainMapper();
        // 写操作返回的实体也带上 _present: 这次真正写进去的列 + 提交了值的关系属性
        initPresent(model);
        for (Field relationField : relationFields) {
            if (ReflectUtil.getFieldValue(model, relationField.getName()) != null) {
                markPresent(model, relationField.getName());
            }
        }
        return afterSaveModel(model);
    }

    /**
     * 按 {@code _present} 更新主表一行
     * <p>
     * 校验顺序: 先看有没有声明写入范围(500005), 再看记录是否存在(500004),
     * 最后才拼列. 只带关系不带列时不会生成 {@code UPDATE ... SET WHERE ...}.
     *
     * @param model 主实体(主键非空)
     */
    private void updateByPresent(BaseDO model) {
        List<String> present = model.getPresent();
        if (present == null || present.isEmpty()) {
            throw new ServiceException(ProjectConstant.ERROR_CODE_PRESENT_REQUIRED,
                    "更新请求需要提供 _present, 用于声明本次要写入的列");
        }
        Class<?> doClass = modelAnnotation.baseDOClass();
        String tableName = TableInfoFactory.ofEntityClass(doClass).getTableName();
        if (mapper.selectOneById(model.getPk()) == null) {
            throw new ServiceException(ProjectConstant.ERROR_CODE_RELATION_NOT_FOUND,
                    "记录 " + model.getPk() + " 在 " + tableName + " 中不存在, 无法更新");
        }
        Map<String, Object> values = columnsToWrite(model, doClass, present);
        if (values.isEmpty()) {
            return;
        }
        mapper.updateColumns(tableName, toItems(values), model.getPk());
    }

    /**
     * 组装"要写哪些列, 各写什么值"
     * <p>
     * {@code present} 为 null 表示"把所有可写列写成 null"(一对一传空对象时的清空语义);
     * 系统字段(pk/created/updated/deleted)永远不写入; 关系属性与 Model 独有的计算属性
     * 在目标表里找不到同名列, 自然被跳过.
     *
     * @param source  源对象(Model 或 DO)
     * @param doClass 目标表 DO
     * @param present 允许写入的属性名, null 表示全列置 null
     * @return 列名(下划线)到值的映射
     */
    private Map<String, Object> columnsToWrite(Object source, Class<?> doClass, List<String> present) {
        Map<String, Object> values = new LinkedHashMap<>();
        if (present == null) {
            for (String name : columnsOf(doClass)) {
                if (ProjectConstant.SYSTEM_FIELDS.contains(name)) {
                    continue;
                }
                values.put(column(name), null);
            }
            return values;
        }
        for (String name : present) {
            if (ProjectConstant.SYSTEM_FIELDS.contains(name)) {
                continue;
            }
            if (findField(doClass, name) == null) {
                continue;
            }
            // 直接从源对象取: Model 可能重声明了父类属性(影子字段), 转成 DO 再取会拿到 null
            values.put(column(name), readProperty(source, name));
        }
        return values;
    }

    /**
     * 把"列名到值"的映射摊平成 {@code [{column, value}]} 列表
     * <p>
     * MyBatis 的 {@code #{values[col]}} 里 {@code col} 是 foreach 变量, 解析时取不到值,
     * 会静默绑成 null. 改成列表后走标准属性访问 {@code #{it.value}}, 取值确定.
     *
     * @param values 列名(下划线)到值的映射
     * @return 列/值对列表, 保持原顺序
     */
    private List<Map<String, Object>> toItems(Map<String, Object> values) {
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map.Entry<String, Object> entry : values.entrySet()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("column", entry.getKey());
            item.put("value", entry.getValue());
            items.add(item);
        }
        return items;
    }

    /**
     * 实体的 {@code _present} 里是否声明了某个属性
     *
     * @param model     实体
     * @param fieldName 属性名
     * @return 声明过则为 true
     */
    private boolean hasPresent(Object model, String fieldName) {
        if (!(model instanceof BaseDO entity)) {
            return false;
        }
        List<String> present = entity.getPresent();
        return present != null && present.contains(fieldName);
    }

    /**
     * 实体上是否至少有一个可写的列值(非 null, 非关系容器属性)
     * <p>
     * MyBatis-Flex 在没有任何可更新列时会拼出 {@code UPDATE t SET  WHERE pk = ?},
     * 所以更新前先判断一下, 避免"只提交了关系数据"时抛 SQL 语法错误.
     *
     * @param model 实体
     * @return true 表示至少有列需要写
     */
    private boolean hasColumnValue(Object model) {
        for (Field field : ReflectUtil.getFieldList(model.getClass())) {
            if (field.getAnnotation(RelationData.class) != null
                    || ProjectConstant.PRIMARY_KEY_FIELD_NAME.equals(field.getName())) {
                continue;
            }
            // _present 是只读标记, 不算"有列要写"
            Column column = field.getAnnotation(Column.class);
            if (column != null && column.ignore()) {
                continue;
            }
            Object value = ReflectUtil.getFieldValue(model, field.getName());
            if (value != null) {
                return true;
            }
        }
        return false;
    }

    /**
     * 真实删除单条数据
     *
     * @param pk PK
     * @return 删除的条数
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public int delAutomaticallyByPk(String pk) {
        mapper = initMapperByMapperClass(modelAnnotation.baseDOMapperClass());
        // DO 继承 BaseDOLogicDeletion, deleteById 由 MyBatis-Flex 改写成 update ... set deleted = 1
        return mapper.deleteById(pk);
    }

    /**
     * 按条件删除
     *
     * @param conditionString 条件
     * @return 删除的条数
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public int delByConditionAutomatically(String conditionString) {
        // 空条件等于无条件, 会整表删除; 字段白名单挡掉来路不明的标识符
        ConditionGuard.validateForDelete(conditionString, modelClass);
        RelationData annotation = modelClass.getAnnotation(RelationData.class);
        if (annotation == null) {
            throw new RuntimeException("没有找到" + modelClass.getName() + "对应的DO");
        }
        mapper = initMapperByMapperClass(annotation.baseDOMapperClass());
        QueryWrapper delCondition = QueryWrapper.create();
        // 与列表/计数共用同一套解析: 引号内内容不会被改写, 关联路径也能用
        delCondition.and(resolveMainCondition(conditionString));
        // 逻辑删除由 MyBatis-Flex 接管: deleteByQuery 会改写成 update ... set deleted = 1
        return mapper.deleteByQuery(delCondition);
    }

    /**
     * 加载一对一关系数据
     *
     * @param model 主实体对象
     * @param field 要取的属性
     * @return 增加了要取的属性的主实体对象
     */
    @Override
    public T loadOneToOneRelation(T model, Field field) {
        return loadOneToOneRelation(model, field, (QueryWrapper) null);
    }

    /**
     * 按条件加载一对一关系
     * 主供后台使用
     *
     * @param model           主实体对象
     * @param field           要加载的属性
     * @param conditionString 子属性的条件(小驼峰字符串形式)
     * @return 按条件加载的一对多关系之后的主实体对象
     */
    @Override
    public T loadOneToOneRelation(T model, Field field, String conditionString) {
        QueryWrapper condition = getConditionByFieldAndConditionString(field, conditionString);
        if (condition == null) {
            return model;
        }
        return loadOneToOneRelation(model, field, condition);
    }

    /**
     * 按条件加载一对一关系
     * 主供后台使用
     *
     * @param model     主实体对象
     * @param field     要取的属性
     * @param condition 子属性的条件(小驼峰形式)
     * @return 按条件加载的一对多关系之后的主实体对象
     */
    @Override
    public T loadOneToOneRelation(T model, Field field, QueryWrapper condition) {
        RelationData fieldRelationDataAnnotation = field.getAnnotation(RelationData.class);
        mapper = initMapperByMapperClass(fieldRelationDataAnnotation.baseDOMapperClass());
        Object result;
        if (StringUtils.isNotBlank(fieldRelationDataAnnotation.mainProperty())) {
            String javaMainFieldName = fieldRelationDataAnnotation.mainProperty();
            if (condition == null) {
                condition = QueryWrapper.create();
            }
            condition.and(column(javaMainFieldName) + " = ?", model.getPk());
            result = mapper.selectListByQuery(condition);
            if (((List) result).size() > 1) {
                throw new TooManyResultsException("查询出的结果过多:表:" + fieldRelationDataAnnotation.baseDOClass() + ",字段:" + javaMainFieldName + ",值:" + model.getPk());
            }
            if (((List) result).size() > 0) {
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
            result = mapper.selectListByQuery(condition);
            if (((List) result).size() > 0) {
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
     * 加载一对多关系
     *
     * @param model 主实体对象
     * @param field 要取的属性
     * @return 增加了要取的属性的主实体对象
     */
    @Override
    public T loadOneToManyRelation(T model, Field field) {
        return loadOneToManyRelation(model, field, (QueryWrapper) null);
    }

    /**
     * 按条件加载一对多关系数据
     * 主供后台使用
     *
     * @param model           主实体对象
     * @param field           需要加载的属性
     * @param conditionString 针对子实体的条件(小驼峰字符串形式)
     * @return 增加了子实体列表的主实体对象
     */
    @Override
    public T loadOneToManyRelation(T model, Field field, String conditionString) {
        QueryWrapper condition = getConditionByFieldAndConditionString(field, conditionString);
        if (condition == null) {
            return model;
        }
        return loadOneToManyRelation(model, field, condition);
    }

    /**
     * 按条件加载一对多关系数据
     * 主供后台使用
     *
     * @param model     主实体对象
     * @param field     需要加载的属性
     * @param condition 针对子实体的条件
     * @return 增加了子实体列表的主实体对象
     */
    @Override
    public T loadOneToManyRelation(T model, Field field, QueryWrapper condition) {
        RelationData fieldAnnotation = field.getAnnotation(RelationData.class);
        mapper = initMapperByMapperClass(fieldAnnotation.baseDOMapperClass());
        String javaMainFieldName = fieldAnnotation.mainProperty();
        if (condition == null) {
            condition = QueryWrapper.create();
        }
        condition.and(column(javaMainFieldName) + " = ?", model.getPk());
        Object result = mapper.selectListByQuery(condition);
        ReflectUtil.setFieldValue(model, field.getName(), result);
        return model;
    }

    /**
     * 加载多对多关系
     *
     * @param model 主实体对象
     * @param field 要加载的属性
     * @return 增加了要加载的属性的主实体对象
     */
    @Override
    public T loadManyToManyRelation(T model, Field field) {
        return loadManyToManyRelation(model, field, (QueryWrapper) null);
    }

    /**
     * 按条件加载多对多关系
     * 主供后台使用
     *
     * @param model           主实体对象
     * @param field           要加载的属性
     * @param conditionString 子属性的条件(小驼峰字符串形式)
     * @return 按条件加载的多对多关系之后的主实体对象
     */
    @Override
    public T loadManyToManyRelation(T model, Field field, String conditionString) {
        QueryWrapper condition = getConditionByFieldAndConditionString(field, conditionString);
        if (condition == null) {
            return model;
        }
        return loadManyToManyRelation(model, field, condition);
    }

    /**
     * 保存实体中的一对一关系
     *
     * @param model 主实体
     * @param field 需要保存的字段
     * @return 保存后的主实体
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public T saveOneToOneRelation(T model, Field field) {
        RelationData currentFieldRelationDataAnnotation = field.getAnnotation(RelationData.class);
        Object currentFieldValue = ReflectUtil.getFieldValue(model, field.getName());
        if (StringUtils.isNotBlank(currentFieldRelationDataAnnotation.foreignProperty())) {
            String javaTargetFieldName = currentFieldRelationDataAnnotation.foreignProperty();
            assert currentFieldValue != null;
            ReflectUtil.setFieldValue(model, javaTargetFieldName, ((BaseDO) currentFieldValue).getPk());
        }
        if (StringUtils.isNotBlank(currentFieldRelationDataAnnotation.mainProperty())) {
            mapper = initMapperByMapperClass(currentFieldRelationDataAnnotation.baseDOMapperClass());
            BaseDO targetObject = null;
            try {
                targetObject = (BaseDO) currentFieldRelationDataAnnotation.baseDOClass().getDeclaredConstructor().newInstance();
                targetObject = ReflectUtil.cloneObj(currentFieldValue, targetObject.getClass());
            } catch (ReflectiveOperationException e) {
                e.printStackTrace();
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
                mapper.insert(targetObject);
            } else {
                mapper.update(targetObject, true);
            }
        }
        return model;
    }

    /**
     * 保存实体中的一对多关系(子实体中记录了主实体的pk)
     *
     * @param model 主实体
     * @param field 需要保存的字段
     * @return 保存后的主实体
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public T saveOneToManyRelation(T model, Field field) {
        List currentFieldValue = (List) ReflectUtil.getFieldValue(model, field.getName());
        RelationData currentFieldRelationDataAnnotation = field.getAnnotation(RelationData.class);
        String javaMainFieldName = currentFieldRelationDataAnnotation.mainProperty();
        mapper = initMapperByMapperClass(currentFieldRelationDataAnnotation.baseDOMapperClass());
        // 先把这批子项原来的归属清成 NULL, 再把列表里的子项重新挂上来
        clearRelationReference(currentFieldRelationDataAnnotation.baseDOClass(), javaMainFieldName, model.getPk());
        assert currentFieldValue != null;
        for (Object currentItem : currentFieldValue) {
            if (!StringUtils.isBlank(((BaseDO) currentItem).getPk())) {
                ReflectUtil.setFieldValue(currentItem, javaMainFieldName, model.getPk());
                ((BaseDO) currentItem).setUpdated(new Date());
                mapper.update(currentItem, true);
            } else {
                System.out.println("子表没有pk");
            }
        }
        return model;
    }

    /**
     * 保存实体中的多对多关系(通过中间表连接的,并且关联数据记录在中间表的)
     *
     * @param model 主实体
     * @param field 需要保存的字段
     * @return 保存后的主实体
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public T saveManyToManyRelation(T model, Field field) {
        String javaMainFieldName, javaTargetFieldName;
        RelationData currentFieldRelationDataAnnotation = field.getAnnotation(RelationData.class);
        mapper = initMapperByMapperClass(currentFieldRelationDataAnnotation.relationDOMapperClass());
        javaMainFieldName = currentFieldRelationDataAnnotation.mainProperty();
        javaTargetFieldName = currentFieldRelationDataAnnotation.foreignProperty();
        QueryWrapper condition = QueryWrapper.create()
                .eq(column(javaMainFieldName), model.getPk());
        mapper.deleteByQuery(condition);
        Field relationDataField = null;
        try {
            relationDataField = ReflectUtil.getRelationDataField(Class.forName(((ParameterizedType) field.getGenericType()).getActualTypeArguments()[0].getTypeName()), currentFieldRelationDataAnnotation.relationDOClass());
        } catch (ClassNotFoundException e) {
            e.printStackTrace();
        }
        List currentFieldValue = (List) ReflectUtil.getFieldValue(model, field.getName());
        Object currentRelationDO = new BaseDO();
        assert currentFieldValue != null;
        for (Object currentRelationListItem : currentFieldValue) {
            if (relationDataField != null) {
                currentRelationDO = ReflectUtil.getFieldValue(currentRelationListItem, relationDataField.getName());
            } else {
                try {
                    currentRelationDO = currentFieldRelationDataAnnotation.relationDOClass().getDeclaredConstructor().newInstance();
                } catch (ReflectiveOperationException e) {
                    e.printStackTrace();
                }
            }
            assert currentRelationDO != null;
            ((BaseDO) currentRelationDO).setPk(UUID.randomUUID().toString());
            ReflectUtil.setFieldValue(currentRelationDO, javaMainFieldName, model.getPk());
            ReflectUtil.setFieldValue(currentRelationDO, javaTargetFieldName, ((BaseDO) currentRelationListItem).getPk());
            ((BaseDO) currentRelationDO).setCreated(new Date());
            ((BaseDO) currentRelationDO).setUpdated(new Date());
            mapper.insert(currentRelationDO);
            ((BaseDO) currentRelationDO).setPk(null);
        }
        return model;
    }

    /**
     * 递归保存一个关系属性, 并继续往下保存子实体自己的关系数据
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
    private void saveRelationDeep(Object model, Field field, boolean respectPresent, int depth) {
        if (model == null || depth > ProjectConstant.MAX_RELATION_DEPTH) {
            return;
        }
        if (respectPresent && !hasPresent(model, field.getName())) {
            return;
        }
        RelationData annotation = field.getAnnotation(RelationData.class);
        Object value = ReflectUtil.getFieldValue(model, field.getName());
        if (annotation == null || value == null) {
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
            // 保持原有语义: 传进来的列表就是"这个父实体名下的全部子项",
            // 所以先把旧的外键清掉, 再把列表里的挂上去(未列出的即被解除关系)
            detachOneToMany((BaseDO) model, annotation);
            for (Object child : children) {
                persistChild(child, annotation.baseDOClass(), annotation.baseDOMapperClass(),
                        foreignFieldName, (BaseDO) model, false, respectPresent);
            }
        } else {
            if (StringUtils.isNotBlank(annotation.foreignProperty())) {
                // 外键在主表: 先把对方存下来拿到 pk, 再回写自己的外键, 然后把自己刷回库里
                Object child = children.get(0);
                BaseDO persisted = persistChild(child, annotation.baseDOClass(), annotation.baseDOMapperClass(),
                        null, null, false, false);
                if (persisted != null) {
                    ReflectUtil.setFieldValue(model, annotation.foreignProperty(), persisted.getPk());
                    flushSelf((BaseDO) model, annotation.foreignProperty(), persisted.getPk());
                }
            } else if (StringUtils.isNotBlank(annotation.mainProperty())) {
                for (Object child : children) {
                    // 一对一且外键在子表: 没有主键时先按外键查已有记录, 查到就更新, 查不到才新增
                    persistChild(child, annotation.baseDOClass(), annotation.baseDOMapperClass(),
                            annotation.mainProperty(), (BaseDO) model, true, respectPresent);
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
     * 取对象的主键, 没有主键属性时返回 null
     *
     * @param obj 实体对象
     * @return 主键字符串
     */
    private String pkOf(Object obj) {
        if (obj == null) {
            return null;
        }
        Object value = ReflectUtil.getFieldValue(obj, ProjectConstant.PRIMARY_KEY_FIELD_NAME);
        return value == null ? null : value.toString();
    }

    /**
     * 保存多对多关系(含无限层): 先清掉该父实体的中间表记录, 再按当前列表重建
     *
     * @param parent     父实体(已落库)
     * @param annotation 关系注解
     * @param children   关系目标实体列表
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private void saveManyToManyDeep(BaseDO parent, RelationData annotation, List<Object> children) {
        // 用局部变量握住中间表的 Mapper: persistChild 会把全局 mapper 换成目标表的 Mapper
        Mapper relationMapper = initMapperByMapperClass(annotation.relationDOMapperClass());
        relationMapper.deleteByQuery(QueryWrapper.create().eq(column(annotation.mainProperty()), parent.getPk()));
        if (children.isEmpty()) {
            return;
        }
        Class<?> targetClass = annotation.baseDOClass() == Object.class ? null : annotation.baseDOClass();
        Field relationDataField = ReflectUtil.getRelationDataField(
                children.get(0).getClass(), annotation.relationDOClass());
        Set<String> savedTargetPk = new HashSet<>();
        for (Object child : children) {
            BaseDO target = persistChild(child, targetClass, annotation.baseDOMapperClass(), null, null, false, false);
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
     * 解除一对多关系: 把子表里指向该父实体的外键清空
     * <p>
     * 与原来的 saveOneToManyRelation 行为一致——先清空再重挂,
     * 这样"列表里没有的子项"就等于被移出了关系.
     *
     * @param parent     父实体
     * @param annotation 关系注解
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private void detachOneToMany(BaseDO parent, RelationData annotation) {
        String foreignFieldName = annotation.mainProperty();
        if (StringUtils.isBlank(foreignFieldName) || StringUtils.isBlank(parent.getPk())) {
            return;
        }
        mapper = initMapperByMapperClass(annotation.baseDOMapperClass());
        clearRelationReference(annotation.baseDOClass(), foreignFieldName, parent.getPk());
    }

    /**
     * 把子表里指向某个父实体的外键清成 SQL NULL
     * <p>
     * 不用"空实体 + ignoreNulls"的方式: {@code ignoreNulls = true} 会把要清空的这一列
     * 一起跳过, 拼出 {@code UPDATE ... SET WHERE ...} 这种非法语句;
     * 改成 {@code false} 又会把实体里所有 null 字段一并写入, 整行数据被清空。
     * 所以这里显式 SET 该列为 NULL。
     *
     * @param doClass      子表对应的 DO 类型
     * @param foreignField 外键属性名(驼峰)
     * @param parentPk     父实体主键
     */
    private void clearRelationReference(Class<?> doClass, String foreignField, String parentPk) {
        TableInfo tableInfo = TableInfoFactory.ofEntityClass(doClass);
        mapper.clearReference(tableInfo.getTableName(), column(foreignField), parentPk);
    }

    /**
     * 把关系外键写回主表自己那一行
     * <p>
     * 一对一(外键挂在主表上)的时候, 子实体要先存下来才能拿到 pk,
     * 这时主表行已经落库了, 得再写一次把外键补上.
     * 只写这一列, 不碰主表其余字段.
     *
     * @param model          主实体(Model 或 DO)
     * @param foreignFieldName 外键属性名(驼峰)
     * @param foreignPk      外键值
     */
    private void flushSelf(Object model, String foreignFieldName, String foreignPk) {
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
        Mapper parentMapper = initMapperByMapperClass(annotation.baseDOMapperClass());
        String tableName = TableInfoFactory.ofEntityClass(annotation.baseDOClass()).getTableName();
        Map<String, Object> values = new LinkedHashMap<>();
        values.put(column(foreignFieldName), foreignPk);
        parentMapper.updateColumns(tableName, toItems(values), rawModel.getPk());
    }

    /**
     * 把 Model(或 DO) 复制成指定 DO 的新实例
     * <p>
     * 不用 {@code ReflectUtil.cloneObj}: 它遇到 Model 独有的属性(比如 studentsCount)
     * 会因为目标 DO 上没有对应的 setter 而抛异常, 然后吞掉异常返回 null,
     * 结果就是"看着成功, 其实一行没写". 这里只复制两边都有的同类型属性.
     *
     * @param source  源对象
     * @param doClass 目标 DO 类
     * @return 新的 DO 实例
     */
    private BaseDO toDO(Object source, Class<?> doClass) {
        if (source == null || doClass == null) {
            return null;
        }
        BaseDO target;
        try {
            target = (BaseDO) doClass.getDeclaredConstructor().newInstance();
        } catch (ReflectiveOperationException e) {
            throw new ServiceException("无法创建 " + doClass.getName() + " 实例");
        }
        // Model 里有为挂 @Keywords 而重声明父类属性(name)的情况: 派生类的字段先被复制,
        // 父类的同名影子字段(值为 null)随后会把它覆盖掉, 所以每个目标字段只写第一次
        Set<String> copied = new HashSet<>();
        for (Field sourceField : ReflectUtil.getFieldList(source.getClass())) {
            if (!copied.add(sourceField.getName())) {
                continue;
            }
            // _present 是输出用的只读标记, 不参与落库
            Column column = sourceField.getAnnotation(Column.class);
            if (column != null && column.ignore()) {
                continue;
            }
            Field targetField = findField(doClass, sourceField.getName());
            if (targetField == null || !targetField.getType().isAssignableFrom(sourceField.getType())) {
                // 目标表里没有这个属性, 或者类型对不上(比如 Model 上是 LocalDateTime, DO 上是 Date)
                continue;
            }
            try {
                sourceField.setAccessible(true);
                targetField.setAccessible(true);
                // 用 getter 取值: 子类可能重声明了父类属性, 直接读字段会拿到 null 的影子字段
                targetField.set(target, readProperty(source, sourceField.getName()));
            } catch (IllegalAccessException | SecurityException e) {
                // 单个属性复制不了就跳过, 不影响整体落库
            }
        }
        return target;
    }

    /**
     * 读对象属性值: 优先走 getter, 取不到再退回字段反射
     * <p>
     * Model 常常重声明父类属性(比如为了挂 {@code @Keywords} 而重写 {@code name}),
     * 这时直接读字段可能读到父类那个值为 null 的影子字段, getter 才是反序列化
     * 真正写入的那一份.
     *
     * @param obj      源对象
     * @param property 属性名
     * @return 属性值
     */
    private Object readProperty(Object obj, String property) {
        String suffix = property.substring(0, 1).toUpperCase() + property.substring(1);
        for (String prefix : new String[]{"get", "is"}) {
            try {
                java.lang.reflect.Method getter = obj.getClass().getMethod(prefix + suffix);
                return getter.invoke(obj);
            } catch (NoSuchMethodException ignored) {
                // 没有这个 getter, 换下一个前缀
            } catch (Exception e) {
                return null;
            }
        }
        return ReflectUtil.getFieldValue(obj, property);
    }

    /**
     * 沿继承链找属性
     */
    private Field findField(Class<?> clazz, String fieldName) {
        for (Class<?> current = clazz; current != null && current != Object.class; current = current.getSuperclass()) {
            try {
                return current.getDeclaredField(fieldName);
            } catch (NoSuchFieldException ignored) {
                // 继续往父类找
            }
        }
        return null;
    }

    /**
     * 落库单个子实体
     * <p>
     * 没有主键就是强制新增(主键由后端生成), 有主键就是更新:
     * 更新前要求提供 {@code _present}(500005), 记录必须存在(500004), 只写声明过的列.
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
     * @param enforcePresent    带主键的子实体是否必须提供 {@code _present}(更新路径为 true, 新增路径为 false)
     * @return 落库后的 DO 对象(含主键)
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private BaseDO persistChild(Object source, Class baseDOClass, Class baseDOMapperClass,
                                String foreignFieldName, BaseDO parent,
                                boolean lookupExisting, boolean enforcePresent) {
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
        mapper = initMapperByMapperClass(baseDOMapperClass);
        String tableName = TableInfoFactory.ofEntityClass(baseDOClass).getTableName();
        String sourcePk = targetDO.getPk();
        boolean sourceHadPk = StringUtils.isNotBlank(sourcePk);
        String pk = sourcePk;
        boolean isNew = !sourceHadPk;
        boolean matchedByForeign = false;
        if (isNew && lookupExisting && StringUtils.isNotBlank(foreignFieldName) && parent != null) {
            Object existing = mapper.selectOneByQuery(
                    QueryWrapper.create().eq(column(foreignFieldName), parent.getPk()));
            if (existing instanceof BaseDO existingDO && StringUtils.isNotBlank(existingDO.getPk())) {
                pk = existingDO.getPk();
                targetDO.setPk(pk);
                isNew = false;
                matchedByForeign = true;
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
            mapper.insert(targetDO);
        } else {
            List<String> present = presentOf(source);
            Map<String, Object> values;
            if (sourceHadPk && !enforcePresent) {
                // 新增路径下带主键的子实体只是"引用已有记录": 校验存在, 但不改它自己的列
                if (mapper.selectOneById(pk) == null) {
                    throw new ServiceException(ProjectConstant.ERROR_CODE_RELATION_NOT_FOUND,
                            "子实体 " + pk + " 在 " + tableName + " 中不存在, 无法挂接");
                }
                values = new LinkedHashMap<>();
            } else {
                if (sourceHadPk) {
                    // 客户端明确指定了主键: 必须说明要写哪些列, 且记录必须存在
                    if (present == null || present.isEmpty()) {
                        throw new ServiceException(ProjectConstant.ERROR_CODE_PRESENT_REQUIRED,
                                "子实体 " + pk + " 的更新请求需要提供 _present, 用于声明本次要写入的列");
                    }
                    if (mapper.selectOneById(pk) == null) {
                        throw new ServiceException(ProjectConstant.ERROR_CODE_RELATION_NOT_FOUND,
                                "子实体 " + pk + " 在 " + tableName + " 中不存在, 无法更新");
                    }
                } else if (!matchedByForeign) {
                    throw new ServiceException(ProjectConstant.ERROR_CODE_RELATION_NOT_FOUND,
                            "子实体 " + pk + " 在 " + tableName + " 中不存在, 无法更新");
                }
                values = columnsToWrite(source, baseDOClass, present);
            }
            if (StringUtils.isNotBlank(foreignFieldName) && parent != null) {
                // 外键由关系本身决定, 不受子实体 _present 影响
                values.put(column(foreignFieldName), parent.getPk());
            }
            if (!values.isEmpty()) {
                mapper.updateColumns(tableName, toItems(values), pk);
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
     * 取对象上的 {@code _present}, 没有则返回 null
     *
     * @param source 实体对象
     * @return 声明的属性名列表
     */
    private List<String> presentOf(Object source) {
        return source instanceof BaseDO entity ? entity.getPresent() : null;
    }

    /**
     * 按条件加载多对多关系
     * 主供后台使用
     *
     * @param model     主实体对象
     * @param field     要加载的属性
     * @param condition 子属性的条件(小驼峰形式)
     * @return 按条件加载的多对多关系之后的主实体对象
     */
    @Override
    public T loadManyToManyRelation(T model, Field field, QueryWrapper condition) {
        RelationData fieldRelationDataAnnotation = field.getDeclaredAnnotation(RelationData.class);
        mapper = initMapperByMapperClass(fieldRelationDataAnnotation.relationDOMapperClass());
        String javaMainFieldName = fieldRelationDataAnnotation.mainProperty();
        Object result = null;
        QueryWrapper relationCondition = QueryWrapper.create()
                .eq(column(javaMainFieldName), model.getPk());
        Object relationResults = mapper.selectListByQuery(relationCondition);
        if (((List) relationResults).size() > 0) {
            List<String> targetPkList = new ArrayList<>();
            String javaTargetFieldName = fieldRelationDataAnnotation.foreignProperty();
            for (Object target : (List) relationResults) {
                targetPkList.add(Objects.requireNonNull(ReflectUtil.getFieldValue(target, javaTargetFieldName)).toString());
            }
            if (condition == null) {
                condition = QueryWrapper.create();
            }
            condition.in(column(ProjectConstant.PRIMARY_KEY_FIELD_NAME), targetPkList);
            Class realSlaveDOClass = null;
            try {
                realSlaveDOClass = Class.forName(((ParameterizedType) field.getGenericType()).getActualTypeArguments()[0].getTypeName());
            } catch (ClassNotFoundException e) {
                e.printStackTrace();
            }
            assert realSlaveDOClass != null;
            mapper = initMapperByMapperClass(fieldRelationDataAnnotation.baseDOMapperClass());

            result = mapper.selectListByQuery(condition);
            Field relationDataField = ReflectUtil.getRelationDataField(realSlaveDOClass, fieldRelationDataAnnotation.relationDOClass());
            if (relationDataField != null) {
                result = fillRelationData(field, relationDataField, realSlaveDOClass, (List) relationResults, (List) result);
            }
        }
        ReflectUtil.setFieldValue(model, field.getName(), result);
        return model;
    }

    /**
     * 取本实体对应的单表 mapper
     * <p>
     * 每次调用都向 sqlSession 现取, 不缓存到实例字段 —— service 是单例,
     * 任何缓存到字段上的 mapper 都会在并发请求之间互相覆盖。
     *
     * @return 单表 mapper
     */
    @Override
    public Mapper<?> getMapper() {
        return initMainMapper();
    }

    /**
     * 取本 service 管辖的 DO 类型
     *
     * @return DO 的 Class
     */
    @Override
    public Class<?> getBaseDOClass() {
        return modelBaseDOClass;
    }

    /**
     * 关系装载时的取数入口, 默认就是查一次自己这张表
     * <p>
     * 子类覆写它可以定制"作为子实体出现"时的行为, 上下文里带着
     * 父实体类型、关系字段名和本次涉及的键集合。
     *
     * @param condition 由关系注解推导出的查询条件
     * @param context   这次装载的调用现场
     * @return 子实体列表
     */
    @Override
    @SuppressWarnings("unchecked")
    public List<T> listForRelationLoad(QueryWrapper condition, RelationLoadContext context) {
        Mapper<?> m = initMainMapper();
        List<T> result = new ArrayList<>();
        for (Object row : m.selectListByQuery(condition)) {
            // 统一转成 Model 类型, 让覆写者可以直接拿到业务模型设置派生字段
            result.add((T) toDeclaredType(row, modelClass));
        }
        return result;
    }

    /**
     * 按注解取目标实体的 service
     *
     * @param annotation 关系注解
     * @return service 实例, 注解没指定时返回 null
     */
    private ModelService<?> resolveService(RelationData annotation) {
        Class<? extends ModelService> serviceClass = annotation.baseServiceClass();
        if (serviceClass == ModelService.class) {
            return null;
        }
        ModelService<?> service = applicationContext.getBean(serviceClass);
        Class<?> serviceDO = service.getBaseDOClass();
        if (serviceDO != null && !serviceDO.equals(annotation.baseDOClass())) {
            throw new IllegalStateException("关系注解配置不一致: service " + serviceClass.getSimpleName()
                    + " 管辖 " + serviceDO.getSimpleName()
                    + ", 但注解声明的 baseDOClass 是 " + annotation.baseDOClass().getSimpleName());
        }
        return service;
    }

    /**
     * 关系装载的统一取数入口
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
    private List queryRelationTargets(QueryWrapper query, RelationData annotation,
                                      List<?> models, Field field, List<String> keys) {
        ModelService<?> service = resolveService(annotation);
        if (service != null) {
            Class<?> parentType = models.isEmpty() ? null : models.get(0).getClass();
            return service.listForRelationLoad(query, new RelationLoadContext(parentType, field.getName(), keys));
        }
        Mapper<?> m = (Mapper<?>) initMapperByMapperClass(annotation.baseDOMapperClass());
        return m.selectListByQuery(query);
    }

    /**
     * 取实体注释模型
     *
     * @return 带注释的实体模型
     */
    @Override
    public SortedMap getSchema() {
        SortedMap<String, Object> mainMap = new TreeMap<>();
        Schema ann = modelClass.getAnnotation(Schema.class);
        if (ann != null && StringUtils.isNotBlank(ann.description())) {
            mainMap.put(modelClass.getSimpleName() + " (" + ann.description() + ")", genExample(modelClass, true));
        } else {
            mainMap.put(modelClass.getSimpleName(), genExample(modelClass, true));
        }

        return mainMap;
    }

    /**
     * 批量持久化
     * <p>
     * 写入语义是"整列覆盖": 主键为空的行插入, 主键非空的行全列更新。
     * 不看 {@code _present} —— 那是 {@link #saveAutomatically} 的语义。
     * <p>
     * 拆成插入和更新两批下发, 避免逐条重取 mapper、逐条开事务。
     *
     * @param models 需要存储的实体列表
     * @return 已保存的实体列表, 顺序与入参一致
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    @SuppressWarnings({"unchecked", "rawtypes"})
    public List<T> save(List<T> models) {
        Mapper m = initMainMapper();
        Date now = new Date();
        List<T> insertList = new ArrayList<>();
        List<T> updateList = new ArrayList<>();
        for (T item : models) {
            item.setUpdated(now);
            if (StringUtils.isBlank(item.getPk())) {
                item.setPk(UUID.randomUUID().toString());
                item.setCreated(now);
                insertList.add(item);
            } else {
                updateList.add(item);
            }
        }
        if (!insertList.isEmpty()) {
            m.insertBatch(insertList);
        }
        if (!updateList.isEmpty()) {
            // BaseMapper 没有批量更新方法, 用 Db 的批量执行器: 同一 SqlSession 里逐条下发,
            // 语义与原来的 update(entity, true) 一致(忽略 null 列)
            Db.executeBatch(updateList, Mapper.class, (mm, entity) -> mm.update(entity, true));
        }
        // 直接返回入参集合: 内部按"插入/更新"分流过, 另建结果集会打乱顺序;
        // 且 pk/created/updated 已回写到同一批对象上
        return models;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean deleteById(String id) {
        mapper = initMainMapper();
        mapper.deleteById(id);
        return true;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean deleteByIds(String ids) {
        mapper = initMainMapper();
        mapper.deleteBatchByIds(splitIds(ids));
        return true;
    }

    @Override
    public T findById(String id) {
        mapper = initMainMapper();
        return (T) mapper.selectOneById(id);
    }

    @Override
    public T findBy(String fieldName, Object value) throws TooManyResultsException {
        mapper = initMainMapper();
        return (T) mapper.selectOneByQuery(QueryWrapper.create().eq(column(fieldName), value));
    }

    @Override
    public List<T> findByIds(String ids) {
        mapper = initMainMapper();
        return mapper.selectListByIds(splitIds(ids));
    }

    @Override
    public List<T> findByCondition(QueryWrapper condition) {
        mapper = initMainMapper();
        return mapper.selectListByQuery(condition);
    }

    @Override
    public List<T> findAll() {
        mapper = initMainMapper();
        return mapper.selectAll();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int deleteByCondition(QueryWrapper condition) {
        mapper = initMainMapper();
        return mapper.deleteByQuery(condition);
    }

    @Override
    public int getCountByCondition(String conditionString) {
        QueryWrapper condition = QueryWrapper.create();
        if (StringUtils.isNotBlank(conditionString)) {
            // 和列表查询走同一套条件解析, 关联路径同样生效
            condition.and(resolveMainCondition(conditionString));
        }
        return getCountByCondition(condition);
    }

    /**
     * 根据条件取数量
     *
     * @param condition condition对象
     * @return 符合条件的数量
     */
    @Override
    public int getCountByCondition(QueryWrapper condition) {
        mapper = initMainMapper();
        return (int) mapper.selectCountByQuery(condition);
    }

    /**
     * 自定义取数据的方法, 该方法会在挂完关系之后执行
     * 以满足自定义数据结构的需求
     *
     * @param model     已经查询到的实体
     * @param relations 关系数据列表
     * @return 自定义实体
     */
    @Override
    public T afterGetModel(T model, String relations) {
        return model;
    }

    /**
     * 保存自定莫模型之前需要做的事.
     * 这里可以实现自定义的存储.
     * 还可以通过返回值控制是否继续使用save方法进行保存
     * true: 继续保存
     * false: 不继续保存(默认走标准保存流程, 需要特殊处理的子类重写本方法并返回 false)
     *
     * @param model 自定义数据模型
     * @return 是否继续使用save方法进行保存
     */
    @Override
    public boolean beforeSaveModel(T model) {
        return true;
    }

    /**
     * 保存自定义模型之后需要做的事.
     * 这里也可以实现自定义存储, 多线程记录啊, 什么的.
     *
     * @param model 自定义数据模型
     * @return 保存完之后的数据模型
     */
    @Override
    public T afterSaveModel(T model) {
        return model;
    }

    /**
     * 生成List类型的实体注释实例
     *
     * @param cls 主类型
     * @return 包含一个实体注释实例的List
     */
    private List genListExample(Class cls) {
        List<Object> list = new ArrayList<>();
        list.add(genExample(cls, false));
        return list;
    }

    /**
     * 创建实体的注释实例
     *
     * @param cls        实体类型
     * @param isMainType 是否是主实体.如果是主实体,则不产生关系数据的数据模型
     * @return 带注释的实体模型Map
     */
    private Map genExample(Class cls, boolean isMainType) {
        Schema ann;
        RelationData relationAnn;
        Map<String, Object> map = new HashMap<>();
        StringBuilder description;
        if (cls == List.class) {
            return null;
        }
        List<Field> fieldList = ReflectUtil.getFieldList(cls);
        assert fieldList != null;
        for (Field field : fieldList) {
            description = new StringBuilder();
            ann = field.getAnnotation(Schema.class);
            relationAnn = field.getAnnotation(RelationData.class);
            if (relationAnn != null) {
                if (isMainType && relationAnn.isRelation()) {
                    continue;
                }
            }
            if (ReflectUtil.isWrapType(field)) {
                if (ann != null) {
                    if (field.getName().endsWith(ProjectConstant.PRIMARY_KEY_FIELD_NAME) || field.getName().equals("created") || field.getName().equals("updated")) {
                        continue;
                    }
                    if (relationAnn != null && relationAnn.isRelation() && field.getName().equals(ProjectConstant.PRIMARY_KEY_FIELD_NAME)) {
                        continue;
                    }
                    description.append(field.getType().getSimpleName());
                    map.put(field.getName() + " (" + ann.description() + ")", description.toString());
                }
            } else if (relationAnn != null) {
                if (relationAnn.isRelation() || isMainType) {
                    if (field.getType() == List.class) {
                        if (ann != null) {
                            map.put(field.getName() + " (" + ann.description() + ")", genListExample((Class) ((ParameterizedType) field.getGenericType()).getActualTypeArguments()[0]));
                        } else {
                            map.put(field.getName(), genListExample((Class) ((ParameterizedType) field.getGenericType()).getActualTypeArguments()[0]));
                        }
                    } else {
                        if (ann != null) {
                            map.put(field.getName() + " (" + ann.description() + ")", genExample(field.getType(), false));
                        } else {
                            map.put(field.getName(), genExample(field.getType(), false));
                        }
                    }
                }
            }
        }
        return map;
    }

    private QueryWrapper getConditionFromConditionString(Class baseDOClass, String conditionString) {
        QueryWrapper condition = QueryWrapper.create();
        if (StringUtils.isNotBlank(conditionString)) {
            condition.and(getDBConditionString(conditionString));
        }
        return condition;
    }

    private QueryWrapper getConditionByFieldAndConditionString(Field field, String conditionString) {
        RelationData annotation = field.getAnnotation(RelationData.class);
        if (annotation == null) {
            return null;
        }
        return getConditionFromConditionString(annotation.baseDOClass(), conditionString);
    }

    /**
     * 将小驼峰条件转化为数据库格式条件
     * 此方法不影响单引号以内的内容
     *
     * @param condition 小驼峰的条件
     * @return 数据库中的下划线条件
     */
    private String getDBConditionString(String condition) {
        return CaseFormat.LOWER_CAMEL.to(CaseFormat.LOWER_UNDERSCORE, condition);
    }

    /**
     * 主表查询条件的统一入口: 先转下划线列名, 再把关联路径改写成 exists 子查询
     * <p>
     * 只有这样, "班主任姓李" 这类跨表的条件才能在查班级时生效.
     *
     * @param condition 前端传来的小驼峰条件
     * @return 可直接拼进 SQL 的条件片段
     */
    private String resolveMainCondition(String condition) {
        if (StringUtils.isBlank(condition)) {
            return condition;
        }
        String dbCondition = NameUtil.transToDBCondition(condition);
        return RelationConditionResolver.resolve(modelClass, dbCondition);
    }

    /**
     * 分页参数兜底: 页码小于 1 按第 1 页处理
     */
    private int normalizePage(int page) {
        return page < 1 ? 1 : page;
    }

    /**
     * 分页参数兜底: 每页条数小于 1 用默认值, 超过 1000 按 1000 处理
     * <p>
     * 不兜底的话 {@code LIMIT} 会收到负数/0, 数据库直接报语法错误, 前端只能看到一个 500.
     */
    private int normalizeSize(int size) {
        if (size < 1) {
            return ProjectConstant.DEFAULT_PAGE_SIZE;
        }
        return Math.min(size, ProjectConstant.MAX_PAGE_SIZE);
    }


    /**
     * 应用排序参数, 支持 "updated desc" / "name asc, created desc" 形式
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
    private void applyOrderBy(QueryWrapper query, String orderBy) {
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
            String relationExpression = RelationConditionResolver.buildOrderExpression(modelClass, field);
            if (relationExpression != null) {
                query.orderByUnSafely(relationExpression + (asc ? " asc" : " desc"));
                continue;
            }
            throw orderByError("不支持的排序字段 [" + field + "], 可用字段: " + String.join(", ", allowed.keySet())
                    + "; 关系字段按 \"关系属性.字段\" 排序, 仅支持一对一关系");
        }
    }

    /**
     * 可以被 order by 的列名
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
    private Map<String, String> orderableColumns() {
        Map<String, String> columns = new LinkedHashMap<>();
        for (Field field : ReflectUtil.getFieldList(modelAnnotation.baseDOClass())) {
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
     * 把前端传入的排序字段解析成真实列名
     * <p>
     * 依次尝试: 原样命中(驼峰或下划线)、小写后命中。解析不出返回 null,
     * 由调用方抛 500002, 绝不把未识别的字符串拼进 SQL。
     *
     * @param field   前端传入的排序字段
     * @param allowed {@link #orderableColumns()} 的可排序映射
     * @return 真实列名, 无法识别时返回 null
     */
    private String resolveOrderColumn(String field, Map<String, String> allowed) {
        String columnName = allowed.get(field);
        if (columnName != null) {
            return columnName;
        }
        return allowed.get(field.toLowerCase(Locale.ROOT));
    }

    /**
     * 构造排序参数错误
     *
     * @param reason 具体原因
     * @return 业务异常
     */
    private ServiceException orderByError(String reason) {
        return new ServiceException(ProjectConstant.ERROR_CODE_ORDER_BY, reason);
    }

    /**
     * 小驼峰属性名转数据库列名
     *
     * @param javaFieldName java 属性名
     * @return 数据库列名
     */
    private String column(String javaFieldName) {
        return CaseFormat.LOWER_CAMEL.to(CaseFormat.LOWER_UNDERSCORE, javaFieldName);
    }

    /**
     * 逗号分隔的 id 串转 id 列表
     *
     * @param ids 形如 "1,2,3" 的字符串
     * @return id 列表
     */
    private List<String> splitIds(String ids) {
        List<String> idList = new ArrayList<>();
        if (StringUtils.isBlank(ids)) {
            return idList;
        }
        for (String id : ids.split(",")) {
            if (StringUtils.isNotBlank(id)) {
                idList.add(id.trim());
            }
        }
        return idList;
    }

    /**
     * 初始化本类的mapper对象
     */
    private Mapper initMainMapper() {
        return initMapperByMapperClass(modelAnnotation.baseDOMapperClass());
    }

    /**
     * 根据Mapper类名取对应的mapper
     *
     * @param mapperClass Mapper类名
     * @return 对应的单表mapper对象
     */
    private Mapper initMapperByMapperClass(Class mapperClass) {
        return (Mapper) sqlSession.getMapper(mapperClass);
    }

    /**
     * 灌入关系描述数据
     *
     * @param field             主实体中的关系数据属性
     * @param relationDataField 子实体中存储关系描述数据的属性
     * @param realSlaveDOClass  真实的关系实体类型(包含Map&lt;String,Object&gt;的真正的Model类
     * @param relationResults   数据库中查询出来的关系表数据结果
     * @param resultFromDB      数据库中查询出来的真正的子实体列表
     * @return 已经灌完关系数据的实体
     */
    private Object fillRelationData(Field field, Field relationDataField, Class realSlaveDOClass, List relationResults, List resultFromDB) {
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
     * 验证Model
     *
     * @param model 输入的实体
     */
    private void validateModelToSave(T model) {
        for (Field field : modelBaseDOClass.getDeclaredFields()) {
            if (field.isAnnotationPresent(Validate.class)) {
                if (field.getType() == String.class) {
                    validateStringField(model, field);
                }
            }
        }
    }

    /**
     * 验证字符串长度
     *
     * @param model 输入的实体
     * @param field 要判断的属性
     */
    private void validateStringField(T model, Field field) {
        Validate validateAnnotation = field.getAnnotation(Validate.class);
        String value = (String) ReflectUtil.getFieldValue(model, field.getName());
        assert value != null;
        if (validateAnnotation.stringMaxLength() < value.length()) {
            SysServiceException exceptionDO = new SysServiceException();
            exceptionDO.setMessage("信息长度超过限制（" + field.getName() + "）：" + validateAnnotation.stringMaxLength());
            exceptionDO.setCode(500);
            exceptionDO.setTitle("提交信息失败");
            exceptionDO.setReason(exceptionDO.getMessage());
            throw new ServiceException(exceptionDO);
        }
    }
}
