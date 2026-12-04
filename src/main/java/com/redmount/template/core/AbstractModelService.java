package com.redmount.template.core;

import com.alibaba.fastjson2.JSON;
import com.github.pagehelper.PageHelper;
import com.github.pagehelper.PageInfo;
import com.redmount.template.core.annotation.LogicDelete;
import com.redmount.template.core.annotation.RelationData;
import com.redmount.template.core.annotation.Validate;
import com.redmount.template.core.exception.ServiceException;
import com.redmount.template.core.query.ConditionQueryBuilder;
import com.redmount.template.core.query.RelationPathNode;
import com.redmount.template.core.relation.ModelServiceRegistry;
import com.redmount.template.core.relation.RelationCardinality;
import com.redmount.template.core.relation.RelationEdge;
import com.redmount.template.core.relation.RelationGraph;
import com.redmount.template.system.model.SysServiceException;
import com.redmount.template.util.NameUtil;
import com.redmount.template.util.ReflectUtil;
import io.swagger.v3.oas.annotations.media.Schema;
import org.apache.commons.lang3.StringUtils;
import org.apache.ibatis.exceptions.TooManyResultsException;
import org.apache.ibatis.session.SqlSession;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;
import tk.mybatis.mapper.entity.Condition;
import tk.mybatis.mapper.entity.Example;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.util.*;

public abstract class AbstractModelService<T extends BaseDO> implements ModelService<T> {

    private static final Logger log = LoggerFactory.getLogger(AbstractModelService.class);

    private Mapper mapper;

    @Autowired
    private SqlSession sqlSession;

    /**
     * 条件字符串 -> tk.mybatis 结构化条件
     */
    @Autowired
    private ConditionQueryBuilder conditionQueryBuilder;

    /**
     * 关系图: 读写两侧共用的一套关系元数据
     */
    @Autowired
    private RelationGraph relationGraph;

    /**
     * Model 与 Service 的登记表, 保存嵌套对象时用来找到子对象自己的 Service
     */
    @Autowired
    private ModelServiceRegistry modelServiceRegistry;

    /**
     * 嵌套保存的最大层数, 防止前端递一棵巨大的树进来
     */
    private static final int MAX_RELATION_DEPTH = 4;

    /**
     * 当前线程的保存深度, 跨 Service 递归时共享
     */
    private static final ThreadLocal<Integer> SAVE_DEPTH = ThreadLocal.withInitial(() -> 0);

    /**
     * 当前泛型真实类型的Class
     */
    private Class<T> modelClass;
    private RelationData modelAnnotation;
    private Class<T> modelBaseDOClass;

    public AbstractModelService() {
        ParameterizedType pt = (ParameterizedType) this.getClass().getGenericSuperclass();
        modelClass = (Class<T>) pt.getActualTypeArguments()[0];
        if (modelClass.isAnnotationPresent(RelationData.class)) {
            modelBaseDOClass = modelClass.getAnnotation(RelationData.class).baseDOClass();
            modelAnnotation = modelClass.getAnnotation(RelationData.class);
        } else {
            throw new RuntimeException(modelClass.getName() + "没有RelationData注解,不能使用ModeService");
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
        Object baseResult = mapper.selectByPrimaryKey(pk);
        if (baseResult == null) {
            return null;
        }
        T model = ReflectUtil.cloneObj(baseResult, modelClass);
        if (StringUtils.isBlank(relations)) {
            return model;
        }
        return getAutomaticallyWithModel(model, relations);
    }

    /**
     * 给单个实体挂关系
     *
     * @param model     原始实体
     * @param relations 关系数据, 支持点路径(如 adviser.classes)和逗号并列(如 students,adviser.classes)
     * @return 已经挂上关系的实体模型
     */
    @Override
    public T getAutomaticallyWithModel(T model, String relations) {
        if (StringUtils.isNotBlank(relations)) {
            loadRelationsRecursively(model, modelClass, RelationPathNode.parse(relations));
        }
        return afterGetModel(model, relations);
    }

    /**
     * 按解析好的关系路径树逐层挂关系, 支持多级(adviser.classes)与并列路径
     *
     * @param model              当前要挂关系的对象
     * @param currentModelClass  当前对象的 Model 类, 用于提示日志
     * @param nodes              本层要挂的关系字段
     */
    @SuppressWarnings("unchecked")
    private void loadRelationsRecursively(Object model, Class<?> currentModelClass, Map<String, RelationPathNode> nodes) {
        if (model == null || nodes == null || nodes.isEmpty()) {
            return;
        }
        for (RelationPathNode node : nodes.values()) {
            Field field = ReflectUtil.getDeclaredField(model, node.getField());
            if (field == null) {
                log.warn("relations 中的关系字段不存在, 已忽略: {}.{}", currentModelClass.getSimpleName(), node.getField());
                continue;
            }
            RelationData fieldRelationDataAnnotation = field.getAnnotation(RelationData.class);
            if (fieldRelationDataAnnotation == null) {
                log.warn("relations 中的字段未标注 @RelationData, 已忽略: {}.{}", currentModelClass.getSimpleName(), node.getField());
                continue;
            }
            if (fieldRelationDataAnnotation.isRelation()) {
                log.warn("关系描述字段不能展开, 已忽略: {}.{}", currentModelClass.getSimpleName(), node.getField());
                continue;
            }
            T currentModel = (T) model;
            if (fieldRelationDataAnnotation.isOneToMany()) {
                loadOneToManyRelation(currentModel, field);
            } else if (fieldRelationDataAnnotation.isManyToMany()) {
                loadManyToManyRelation(currentModel, field);
            } else {
                loadOneToOneRelation(currentModel, field);
            }
            if (!node.hasChildren()) {
                continue;
            }
            recurseIntoLoadedValue(ReflectUtil.getFieldValue(model, field.getName()), currentModelClass, node.getField(), node.getChildren());
        }
    }

    /**
     * 对刚查出来的关系数据继续往下挂关系
     * 只沿着"本来就是 Model"的对象往下走: 是否把 DO 扩展成 Model 由开发者在字段声明里决定, 框架不代劳
     *
     * @param loadedValue       刚查出来的关系数据(单体或列表)
     * @param currentModelClass 当前对象的 Model 类, 仅用于日志
     * @param fieldName         关系字段名, 仅用于日志
     * @param children          下一层要挂的关系字段
     */
    private void recurseIntoLoadedValue(Object loadedValue, Class<?> currentModelClass, String fieldName, Map<String, RelationPathNode> children) {
        if (loadedValue instanceof List) {
            for (Object item : (List<?>) loadedValue) {
                recurseIntoLoadedItem(item, currentModelClass, fieldName, children);
            }
            return;
        }
        recurseIntoLoadedItem(loadedValue, currentModelClass, fieldName, children);
    }

    /**
     * 单个关系对象继续往下挂关系
     *
     * @param item              关系数据对象
     * @param currentModelClass 当前对象的 Model 类, 仅用于日志
     * @param fieldName         关系字段名, 仅用于日志
     * @param children          下一层要挂的关系字段
     */
    private void recurseIntoLoadedItem(Object item, Class<?> currentModelClass, String fieldName, Map<String, RelationPathNode> children) {
        if (item == null) {
            return;
        }
        if (!isModelClass(item.getClass())) {
            // 裸 DO 不带关系字段, 也没被开发者扩展成 Model, 到此为止
            log.warn("{}.{} 取到的是 {} (非 Model), 不再往下展开", currentModelClass.getSimpleName(), fieldName, item.getClass().getSimpleName());
            return;
        }
        loadRelationsRecursively(item, item.getClass(), children);
    }

    /**
     * 判断一个类是不是 Model(带类级 @RelationData 且指向另一个 DO)
     *
     * @param clazz 待判断的类
     * @return 是 Model 返回 true
     */
    private boolean isModelClass(Class<?> clazz) {
        if (clazz == null || clazz.isInterface() || Modifier.isAbstract(clazz.getModifiers())) {
            return false;
        }
        RelationData annotation = clazz.getAnnotation(RelationData.class);
        return annotation != null && !annotation.baseDOClass().equals(clazz);
    }

    /**
     * 取带关系的列表
     *
     * @param pageInfo  带分页信息的主表列表
     * @param relations 关系数据
     * @return 带关系的实体列表
     */
    @Override
    public PageInfo listAutomaticallyWithRelations(PageInfo pageInfo, String relations) {
        List<Object> resultWithRelations = new ArrayList<>();
        List<T> list = pageInfo.getList();
        for (T item : list) {
            resultWithRelations.add(getAutomaticallyWithModel(item, relations));
        }
        pageInfo.setList(resultWithRelations);
        return pageInfo;
    }

    /**
     * 取符合条件的实体列表(不带关系)
     *
     * @param keywords     关键字
     * @param condition    结构化条件(小驼峰形式)
     * @param conditionRaw 原生SQL条件片段, 非空时 condition 作废
     * @param relations    关系数据
     * @param orderBy      排序
     * @return 带排序和条件的数据实体列表
     */
    @Override
    public PageInfo listAutomaticallyWithoutRelations(String keywords, String condition, String conditionRaw, String relations, String orderBy, int page, int size) {
        List<T> retList = new ArrayList<>();
        List<Field> fields = ReflectUtil.getKeywordsFields(modelClass);
        List<Object> results;
        PageInfo pageInfo = null;
        String rawCondition = normalizeRawCondition(conditionRaw);
        try {
            mapper = (Mapper) sqlSession.getMapper(modelAnnotation.baseDOMapperClass());
            Example example = new Condition(modelAnnotation.baseDOClass());
            Condition.Criteria criteriaKeywords = example.createCriteria();
            Condition.Criteria criteriaCondition = example.createCriteria();
            if (StringUtils.isNotBlank(keywords)) {
                for (Field field : fields) {
                    if (field.getType() != String.class) {
                        throw new IllegalArgumentException("@Keywords 注解只能标记在String类型的字段上:" + field.toString());
                    }
                    criteriaKeywords.orLike(field.getName(), "%" + keywords + "%");
                }
            }
            if (rawCondition != null) {
                // 传了原生片段就只用它, 结构化 condition 一律作废
                log.info("原始条件[{}]: {}", modelClass.getSimpleName(), rawCondition);
                criteriaCondition.andCondition(toRawWhereFragment(rawCondition));
                example.and(criteriaCondition);
            } else if (StringUtils.isNotBlank(condition)) {
                conditionQueryBuilder.applyTo(criteriaCondition, modelClass, condition);
                example.and(criteriaCondition);
            }
            if (modelClass.isAnnotationPresent(LogicDelete.class)) {
                example.and().andNotEqualTo(ProjectConstant.TOMSTONED_FIELD, true).orIsNull(ProjectConstant.TOMSTONED_FIELD);
            }
            if (StringUtils.isNotBlank(orderBy)) {
                example.setOrderByClause(NameUtil.toUnderline(orderBy));
            }

            PageHelper.startPage(page, size);
            results = mapper.selectByCondition(example);
            pageInfo = new PageInfo(results);
            for (Object result : results) {
                retList.add(ReflectUtil.cloneObj(result, modelClass));
            }
            pageInfo.setList(retList);
        } catch (ServiceException e) {
            // 条件非法之类的业务异常必须抛给调用方, 不能被下面的兜底吞掉变成空结果
            throw e;
        } catch (Exception e) {
            if (rawCondition != null) {
                // 原生片段写错时必须显式报错, 否则语法错误会被吞掉变成"查不到数据", 排查成本极高
                throw buildRawConditionException(rawCondition, e);
            }
            e.printStackTrace();
        }
        return pageInfo;
    }

    /**
     * 自动保存
     * <p>
     * 语义约定:
     * POST 与 PATCH 传 false, 关系字段为 null 表示"这块不动";
     * PUT 传 true, 关系字段为 null 表示"解除这一层关系"(实体本身不删)。
     * 只有"本次请求里真的出现过这个字段"才会被当成显式 null, 漏传的字段一律不动 ——
     * 否则前端少传一个关系就会把关系全清掉。
     *
     * @param model 需要保存的数据, 关系数据会按层递归保存下去
     * @return 保存之后的结果
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public T saveAutomatically(T model, boolean forceSaveNull) {
        int depth = SAVE_DEPTH.get();
        if (depth > MAX_RELATION_DEPTH) {
            log.warn("{} 的关系嵌套超过 {} 层, 停止继续向下保存: pk={}", modelClass.getSimpleName(), MAX_RELATION_DEPTH, model.getPk());
            return model;
        }
        SAVE_DEPTH.set(depth + 1);
        try {
            boolean isRoot = depth == 0;
            validateModelToSave(model);
            if (isRoot && !beforeSaveModel(model)) {
                return model;
            }
            String mainPk = model.getPk();
            List<Field> relationFields;
            Object currentFieldValue;

            mapper = initMainMapper();
            if (StringUtils.isBlank(mainPk)) {
                mainPk = UUID.randomUUID().toString();
                model.setPk(mainPk);
                model.setCreated(new Date());
                mapper.insert(model);
            } else {
                // 只传了关系字段(PATCH 里常见)时, 主表没有任何列可更新, 直接跳过.
                // 否则 tk.mybatis 会拼出 "UPDATE 表 WHERE pk=?" 这种没有 SET 的语句, 直接 SQL 语法错误.
                // 但 PUT 例外: 它是整行覆盖, 只传 adviser:null 时一个标量列都没有, 跳过就等于解绑没生效.
                // presentFields 非空说明这是 JSON 请求, 可以安全地做整行覆盖.
                boolean forceWriteMainRow = forceSaveNull && model.getPresentFields() != null
                        && !model.getPresentFields().isEmpty();
                if (forceWriteMainRow || hasUpdatableColumn(model)) {
                    if (forceSaveNull) {
                        // PUT 是全量修改: 标量列按 body 写, 没传的写成 NULL, 不回填.
                        // 只把"关系字段没出现在 body 里"的一对一外键列补回原值, 免得改个名字把关系清掉。
                        restoreAbsentRelationKeys(model, mainPk);
                        // PUT 的语义是全量修改, pk 必须已存在. 一行也没改到说明这条记录不存在,
                        // 按业务异常报出去, 不能静默返回 200 让调用方以为改成功了.
                        if (mapper.updateByPrimaryKey(model) == 0) {
                            throw buildRecordNotFoundException(mainPk);
                        }
                    } else {
                        int updated = mapper.updateByPrimaryKeySelective(model);
                        // 一行也没改到: 记录不存在, 或者值本来就没变化(部分驱动把未变更也算 0).
                        // 用主键再确认一次, 真不存在就报业务异常, 不能让前端以为改成功了.
                        if (updated == 0 && mapper.selectByPrimaryKey(mainPk) == null) {
                            throw buildRecordNotFoundException(mainPk);
                        }
                    }
                } else {
                    log.debug("主表没有可更新字段, 跳过主表更新: {} pk={}", modelClass.getSimpleName(), mainPk);
                }
            }
            relationFields = ReflectUtil.getRelationFields(model);
            for (Field currentField : relationFields) {
                RelationEdge edge = relationGraph.edgeOf(modelClass, currentField.getName());
                if (edge == null || !edge.isWritable()) {
                    // 关系描述数据(course 之类)不在这里编排
                    continue;
                }
                if (!model.isFieldPresent(currentField.getName())) {
                    // 本次请求根本没提这个关系, 一律不动(PUT 也不会清)
                    continue;
                }
                currentFieldValue = ReflectUtil.getFieldValue(model, currentField.getName());
                if (currentFieldValue == null) {
                    // PUT 里显式 null = 解除这一层关系, 实体本身不删; POST/PATCH 里 null = 不动
                    if (forceSaveNull) {
                        clearRelation(model, currentField, currentField.getAnnotation(RelationData.class));
                    }
                    continue;
                }
                saveRelationByEdge(model, edge, currentFieldValue);
            }
            mapper = initMainMapper();
            model.setUpdated(new Date());
            mapper.updateByPrimaryKeySelective(model);
            // 钩子只在最外层跑一次, 嵌套保存不重复触发
            return isRoot ? afterSaveModel(model) : model;
        } finally {
            SAVE_DEPTH.set(depth);
        }
    }

    /**
     * 整行覆盖前, 只回填"本次请求没提到、但物理列上还存着旧值"的关系外键列.
     * <p>
     * PUT 是全量修改: 标量列一律按 body 写, 没传的写成 NULL, 这是它的固有代价, 不做任何回填。
     * 唯一的例外是"一对一且外键在主表"的外键列(如 adviser_pk):
     * 它本质是一个关系字段的物理落点, 关系字段没出现在 body 里就应该整块不动,
     * 否则前端只想改个班级名字, 就会顺手把班主任清掉。
     * 关系字段出现了(哪怕值是 null), 这个外键列就交给关系逻辑决定, 也不回填。
     *
     * @param model  待保存实体
     * @param mainPk 主键
     */
    @SuppressWarnings("unchecked")
    private void restoreAbsentRelationKeys(T model, String mainPk) {
        Set<String> presentFields = model.getPresentFields();
        if (presentFields == null || presentFields.isEmpty()) {
            return;
        }
        mapper = initMainMapper();
        Object currentRow = mapper.selectByPrimaryKey(mainPk);
        if (currentRow == null) {
            return;
        }
        for (RelationEdge edge : relationGraph.edgesOf(modelClass).values()) {
            if (edge.getCardinality() != RelationCardinality.ONE_TO_ONE_MAIN_HOLDS_KEY) {
                continue;
            }
            String foreignKey = edge.getForeignProperty();
            if (StringUtils.isBlank(foreignKey)) {
                continue;
            }
            if (presentFields.contains(edge.getFieldName()) || presentFields.contains(foreignKey)) {
                // 关系字段或外键列本身出现了, 按 body 里的值写
                continue;
            }
            copyColumn(model, currentRow, foreignKey);
        }
    }

    /**
     * 把主表某一列的原值回填到实体上.
     * 只在主表 DO 上存在的列才回填; Model 上的派生字段(studentsCount 之类)本来就不落库。
     */
    private void copyColumn(T model, Object currentRow, String fieldName) {
        Field rowField = ReflectUtil.getField(currentRow.getClass(), fieldName);
        if (rowField == null) {
            return;
        }
        rowField.setAccessible(true);
        try {
            ReflectUtil.setFieldValue(model, fieldName, rowField.get(currentRow));
        } catch (IllegalAccessException e) {
            log.debug("回填字段失败, 已跳过: {}.{}", modelClass.getSimpleName(), fieldName);
        }
    }

    /**
     * 按关系图里的一条边来保存关系数据
     *
     * @param model 主实体
     * @param edge  关系边
     * @param value 本次传入的关系值
     */
    @SuppressWarnings("unchecked")
    private void saveRelationByEdge(T model, RelationEdge edge, Object value) {
        switch (edge.getCardinality()) {
            case ONE_TO_ONE_MAIN_HOLDS_KEY:
            case ONE_TO_ONE_CHILD_HOLDS_KEY:
                saveOneToOneByEdge(model, edge, (BaseDO) value);
                break;
            case ONE_TO_MANY:
                saveOneToManyByEdge(model, edge, (List<Object>) value);
                break;
            case MANY_TO_MANY:
                saveManyToManyByEdge(model, edge, (List<Object>) value);
                break;
            default:
                break;
        }
    }

    /**
     * 保存一对一关系.
     * 外键在主表: 先把子对象存出来(可能是新对象), 再把它的 pk 写回主表外键;
     * 外键在子表: 先把主表 pk 写到子对象外键上, 再存子对象。
     *
     * @param model 主实体
     * @param edge  关系边
     * @param child 子对象
     */
    private void saveOneToOneByEdge(T model, RelationEdge edge, BaseDO child) {
        if (edge.getCardinality() == RelationCardinality.ONE_TO_ONE_MAIN_HOLDS_KEY) {
            saveChildDO(child, edge.getTargetMapperClass());
            ReflectUtil.setFieldValue(model, edge.getForeignProperty(), child.getPk());
        } else {
            ReflectUtil.setFieldValue(child, edge.getMainProperty(), model.getPk());
            saveChildDO(child, edge.getTargetMapperClass());
        }
    }

    /**
     * 保存一对多关系: 先摘掉旧的, 再逐个存子对象并挂回
     *
     * @param model  主实体
     * @param edge   关系边
     * @param children 子对象列表
     */
    private void saveOneToManyByEdge(T model, RelationEdge edge, List<Object> children) {
        detachChildren(edge.getTargetMapperClass(), edge.getTargetDOClass(), edge.getMainProperty(), model.getPk());
        for (Object item : children) {
            BaseDO child = (BaseDO) item;
            ReflectUtil.setFieldValue(child, edge.getMainProperty(), model.getPk());
            saveChildDO(child, edge.getTargetMapperClass());
        }
    }

    /**
     * 保存一个子对象.
     * 子对象本身是 Model(有独立 Service)时, 交给它自己的 Service 递归保存, 从而支持多层嵌套;
     * 否则按本关系的 Mapper 直接写单表。
     *
     * @param child       子对象
     * @param mapperClass 子对象所在表的 Mapper
     */
    @SuppressWarnings("unchecked")
    private void saveChildDO(BaseDO child, Class<?> mapperClass) {
        if (child == null) {
            return;
        }
        ModelService childService = modelServiceRegistry.findByModelClass(child.getClass());
        if (childService != null && !child.getClass().equals(modelClass)) {
            // 子层永远按"增量"保存: 父层的 PUT 语义不应该连带清空子实体自己的关系
            childService.saveAutomatically(child, false);
            return;
        }
        mapper = initMapperByMapperClass(mapperClass);
        boolean isNew = StringUtils.isBlank(child.getPk());
        if (isNew) {
            child.setPk(UUID.randomUUID().toString());
            child.setCreated(new Date());
        }
        child.setUpdated(new Date());
        if (isNew) {
            mapper.insert(child);
        } else {
            mapper.updateByPrimaryKeySelective(child);
        }
    }

    /**
     * 判断实体里是否还有可以写进主表的字段
     * pk / created / updated 由框架维护, 关系字段不进主表, 都不算
     *
     * @param model 待保存的实体
     * @return 有可更新字段返回 true
     */
    private boolean hasUpdatableColumn(Object model) {
        for (Field field : ReflectUtil.getFieldList(model.getClass())) {
            if (Modifier.isStatic(field.getModifiers()) || field.getAnnotation(RelationData.class) != null) {
                continue;
            }
            String fieldName = field.getName();
            if (ProjectConstant.PRIMARY_KEY_FIELD_NAME.equals(fieldName)
                    || ProjectConstant.CREATED_FIELD_NAME.equals(fieldName)
                    || ProjectConstant.UPDATED_FIELD_NAME.equals(fieldName)) {
                continue;
            }
            if (ReflectUtil.getFieldValue(model, fieldName) != null) {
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
        if (modelClass.isAnnotationPresent(LogicDelete.class)) {
            BaseDOLogicDeletion example = new BaseDOLogicDeletion();
            example.setDeleted(true);
            example.setPk(pk);
            Object obj = ReflectUtil.cloneObj(example, modelClass);
            return mapper.updateByPrimaryKeySelective(obj);
        }
        return mapper.deleteByPrimaryKey(pk);
    }

    /**
     * 按条件删除
     *
     * @param conditionString 结构化条件
     * @param conditionRaw    原生SQL条件片段, 非空时 conditionString 作废
     * @return 删除的条数
     */
    @Override
    public int delByConditionAutomatically(String conditionString, String conditionRaw) {
        RelationData annotation = modelClass.getAnnotation(RelationData.class);
        if (annotation == null) {
            throw new RuntimeException("没有找到" + modelClass.getName() + "对应的DO");
        }
        mapper = initMapperByMapperClass(annotation.baseDOMapperClass());
        Condition delCondition = new Condition(annotation.baseDOClass());
        Condition.Criteria delCriteria = delCondition.createCriteria();
        String rawCondition = normalizeRawCondition(conditionRaw);
        if (rawCondition != null) {
            log.info("原始条件删除[{}]: {}", modelClass.getSimpleName(), rawCondition);
            delCriteria.andCondition(toRawWhereFragment(rawCondition));
        } else if (StringUtils.isNotBlank(conditionString)) {
            conditionQueryBuilder.applyTo(delCriteria, modelClass, conditionString);
        }
        if (modelClass.isAnnotationPresent(LogicDelete.class)) {
            T model = null;
            try {
                model = modelClass.newInstance();
            } catch (InstantiationException e) {
                e.printStackTrace();
            } catch (IllegalAccessException e) {
                e.printStackTrace();
            }
            ReflectUtil.setFieldValue(model, ProjectConstant.TOMSTONED_FIELD, true);
            try {
                return mapper.updateByConditionSelective(model, delCondition);
            } catch (RuntimeException e) {
                if (rawCondition != null) {
                    throw buildRawConditionException(rawCondition, e);
                }
                throw e;
            }
        }

        try {
            return mapper.deleteByCondition(delCondition);
        } catch (RuntimeException e) {
            if (rawCondition != null) {
                throw buildRawConditionException(rawCondition, e);
            }
            throw e;
        }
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
        return loadOneToOneRelation(model, field, (Condition) null);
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
        Condition condition = getConditionByFieldAndConditionString(field, conditionString);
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
     * @param field     要加载的属性
     * @param condition 子属性的条件(小驼峰形式)
     * @return 按条件加载的一对多关系之后的主实体对象
     */
    @Override
    public T loadOneToOneRelation(T model, Field field, Condition condition) {
        RelationData fieldRelationDataAnnotation = field.getAnnotation(RelationData.class);
        mapper = initMapperByMapperClass(fieldRelationDataAnnotation.baseDOMapperClass());
        Object result;
        if (StringUtils.isNotBlank(fieldRelationDataAnnotation.mainProperty())) {
            String javaMainFieldName = fieldRelationDataAnnotation.mainProperty();
            if (condition == null) {
                condition = new Condition(fieldRelationDataAnnotation.baseDOClass());
                condition.createCriteria();
            }
            if (field.getType().isAnnotationPresent(LogicDelete.class)) {
                condition.and().andNotEqualTo(ProjectConstant.TOMSTONED_FIELD, true).orIsNull(ProjectConstant.TOMSTONED_FIELD);
            }
            condition.and().andEqualTo(javaMainFieldName, model.getPk());
            result = mapper.selectByCondition(condition);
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
                condition = new Condition(fieldRelationDataAnnotation.baseDOClass());
                condition.createCriteria();
            }
            if (field.getType().isAnnotationPresent(LogicDelete.class)) {
                condition.and().andNotEqualTo(ProjectConstant.TOMSTONED_FIELD, true).orIsNull(ProjectConstant.TOMSTONED_FIELD);
            }
            condition.and().andEqualTo(ProjectConstant.PRIMARY_KEY_FIELD_NAME, pk);
            result = mapper.selectByCondition(condition);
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
        return loadOneToManyRelation(model, field, (Condition) null);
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
        Condition condition = getConditionByFieldAndConditionString(field, conditionString);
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
    public T loadOneToManyRelation(T model, Field field, Condition condition) {
        RelationData fieldAnnotation = field.getAnnotation(RelationData.class);
        mapper = initMapperByMapperClass(fieldAnnotation.baseDOMapperClass());
        Class realSlaveDOClass = fieldAnnotation.baseDOClass();
        String javaMainFieldName = fieldAnnotation.mainProperty();
        if (condition == null) {
            condition = new Condition(realSlaveDOClass);
            condition.createCriteria();
        }
        condition.and().andEqualTo(javaMainFieldName, model.getPk());
        if (field.getType().isAnnotationPresent(LogicDelete.class)) {
            condition.and().andNotEqualTo(ProjectConstant.TOMSTONED_FIELD, true).orIsNull(ProjectConstant.TOMSTONED_FIELD);
        }
        Object result = mapper.selectByCondition(condition);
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
        return loadManyToManyRelation(model, field, (Condition) null);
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
        Condition condition = getConditionByFieldAndConditionString(field, conditionString);
        if (condition == null) {
            return model;
        }
        return loadManyToManyRelation(model, field, condition);
    }

    /**
     * 挂一个关系(定点操作).
     * 不需要回传整个关系列表, 只动指定的目标, 其他关系不受影响。
     *
     * @param pk       主实体主键
     * @param relation 关系字段名
     * @param payload  目标对象, 可以是单个对象或数组
     * @return 受影响的条数
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public int addRelation(String pk, String relation, Object payload) {
        RelationEdge edge = requireWritableEdge(relation);
        T main = requireMainByPk(pk);
        switch (edge.getCardinality()) {
            case ONE_TO_ONE_MAIN_HOLDS_KEY: {
                BaseDO target = toDO(payload, edge.getTargetDOClass());
                saveChildDO(target, edge.getTargetMapperClass());
                ReflectUtil.setFieldValue(main, edge.getForeignProperty(), target.getPk());
                main.setUpdated(new Date());
                mapper = initMainMapper();
                return mapper.updateByPrimaryKeySelective(main);
            }
            case ONE_TO_ONE_CHILD_HOLDS_KEY:
            case ONE_TO_MANY: {
                List<Object> items = toDOList(payload, edge.getTargetDOClass());
                int count = 0;
                for (Object item : items) {
                    BaseDO child = (BaseDO) item;
                    ReflectUtil.setFieldValue(child, edge.getMainProperty(), main.getPk());
                    saveChildDO(child, edge.getTargetMapperClass());
                    count++;
                    if (edge.getCardinality() == RelationCardinality.ONE_TO_ONE_CHILD_HOLDS_KEY) {
                        // 一对一只有一个目标, 多传的忽略
                        break;
                    }
                }
                return count;
            }
            case MANY_TO_MANY:
                return attachManyToMany(main, edge, payload);
            default:
                return 0;
        }
    }

    /**
     * 解除一个关系(定点操作), 目标实体本身不删
     *
     * @param pk       主实体主键
     * @param relation 关系字段名
     * @param targetPk 目标实体主键
     * @return 受影响的条数
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public int removeRelation(String pk, String relation, String targetPk) {
        RelationEdge edge = requireWritableEdge(relation);
        T main = requireMainByPk(pk);
        switch (edge.getCardinality()) {
            case ONE_TO_ONE_MAIN_HOLDS_KEY: {
                Object currentTargetPk = ReflectUtil.getFieldValue(main, edge.getForeignProperty());
                if (currentTargetPk == null || !currentTargetPk.toString().equals(targetPk)) {
                    return 0;
                }
                ReflectUtil.setFieldValue(main, edge.getForeignProperty(), null);
                main.setUpdated(new Date());
                mapper = initMainMapper();
                return mapper.updateByPrimaryKey(main);
            }
            case ONE_TO_ONE_CHILD_HOLDS_KEY:
            case ONE_TO_MANY:
                return detachOne(edge, main.getPk(), targetPk);
            case MANY_TO_MANY: {
                mapper = initMapperByMapperClass(edge.getRelationMapperClass());
                Condition condition = new Condition(edge.getRelationDOClass());
                condition.createCriteria()
                        .andEqualTo(edge.getMainProperty(), main.getPk())
                        .andEqualTo(edge.getForeignProperty(), targetPk);
                return mapper.deleteByCondition(condition);
            }
            default:
                return 0;
        }
    }

    /**
     * 更新关系上的描述数据(如班级-教师关系上的课程名与课时), 只对多对多有效
     *
     * @param pk       主实体主键
     * @param relation 关系字段名
     * @param targetPk 目标实体主键
     * @param payload  关系描述数据
     * @return 受影响的条数
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public int updateRelationData(String pk, String relation, String targetPk, Object payload) {
        RelationEdge edge = requireWritableEdge(relation);
        if (edge.getCardinality() != RelationCardinality.MANY_TO_MANY) {
            throw buildRelationNotWritableException(relation);
        }
        T main = requireMainByPk(pk);
        mapper = initMapperByMapperClass(edge.getRelationMapperClass());
        Condition condition = new Condition(edge.getRelationDOClass());
        condition.createCriteria()
                .andEqualTo(edge.getMainProperty(), main.getPk())
                .andEqualTo(edge.getForeignProperty(), targetPk);
        List existing = mapper.selectByCondition(condition);
        if (existing == null || existing.isEmpty()) {
            throw buildRelationNotWritableException(relation);
        }
        Object relationDO = existing.get(0);
        BaseDO payloadDO = toDO(payload, edge.getRelationDOClass());
        for (Field payloadField : ReflectUtil.getFieldList(payloadDO.getClass())) {
            if (ProjectConstant.PRIMARY_KEY_FIELD_NAME.equals(payloadField.getName())
                    || ProjectConstant.CREATED_FIELD_NAME.equals(payloadField.getName())
                    || ProjectConstant.UPDATED_FIELD_NAME.equals(payloadField.getName())) {
                continue;
            }
            Object value = ReflectUtil.getFieldValue(payloadDO, payloadField.getName());
            if (value != null) {
                ReflectUtil.setFieldValue(relationDO, payloadField.getName(), value);
            }
        }
        ((BaseDO) relationDO).setUpdated(new Date());
        return mapper.updateByPrimaryKeySelective(relationDO);
    }

    /**
     * 把目标挂到中间表上(已存在则更新关系描述数据)
     *
     * @param main    主实体
     * @param edge    关系边
     * @param payload 目标对象
     * @return 受影响的条数
     */
    private int attachManyToMany(T main, RelationEdge edge, Object payload) {
        List<Object> items = toDOList(payload, edge.getTargetDOClass());
        int count = 0;
        for (Object item : items) {
            BaseDO target = (BaseDO) item;
            if (StringUtils.isBlank(target.getPk())) {
                saveChildDO(target, edge.getTargetMapperClass());
            }
            if (StringUtils.isBlank(target.getPk())) {
                continue;
            }
            Field relationDataField = ReflectUtil.getRelationDataField(target.getClass(), edge.getRelationDOClass());
            Object relationData = relationDataField == null ? null : ReflectUtil.getFieldValue(target, relationDataField.getName());
            mapper = initMapperByMapperClass(edge.getRelationMapperClass());
            Condition condition = new Condition(edge.getRelationDOClass());
            condition.createCriteria()
                    .andEqualTo(edge.getMainProperty(), main.getPk())
                    .andEqualTo(edge.getForeignProperty(), target.getPk());
            List existing = mapper.selectByCondition(condition);
            if (existing != null && !existing.isEmpty()) {
                Object relationDO = existing.get(0);
                if (relationData != null) {
                    for (Field payloadField : ReflectUtil.getFieldList(relationData.getClass())) {
                        if (ProjectConstant.PRIMARY_KEY_FIELD_NAME.equals(payloadField.getName())
                                || ProjectConstant.CREATED_FIELD_NAME.equals(payloadField.getName())
                                || ProjectConstant.UPDATED_FIELD_NAME.equals(payloadField.getName())) {
                            continue;
                        }
                        Object value = ReflectUtil.getFieldValue(relationData, payloadField.getName());
                        if (value != null) {
                            ReflectUtil.setFieldValue(relationDO, payloadField.getName(), value);
                        }
                    }
                    ((BaseDO) relationDO).setUpdated(new Date());
                    mapper.updateByPrimaryKeySelective(relationDO);
                }
                count++;
                continue;
            }
            Object relationDO;
            try {
                relationDO = edge.getRelationDOClass().getDeclaredConstructor().newInstance();
            } catch (ReflectiveOperationException e) {
                throw new ServiceException("创建关系对象失败: " + edge.getRelationDOClass().getSimpleName(), e);
            }
            ((BaseDO) relationDO).setPk(UUID.randomUUID().toString());
            ReflectUtil.setFieldValue(relationDO, edge.getMainProperty(), main.getPk());
            ReflectUtil.setFieldValue(relationDO, edge.getForeignProperty(), target.getPk());
            if (relationData != null) {
                for (Field payloadField : ReflectUtil.getFieldList(relationData.getClass())) {
                    if (ProjectConstant.PRIMARY_KEY_FIELD_NAME.equals(payloadField.getName())) {
                        continue;
                    }
                    Object value = ReflectUtil.getFieldValue(relationData, payloadField.getName());
                    if (value != null) {
                        ReflectUtil.setFieldValue(relationDO, payloadField.getName(), value);
                    }
                }
            }
            ((BaseDO) relationDO).setCreated(new Date());
            ((BaseDO) relationDO).setUpdated(new Date());
            mapper.insert(relationDO);
            count++;
        }
        return count;
    }

    /**
     * 摘掉某一个子对象上的外键(只断这一个, 不碰同主实体下的其他子对象)
     */
    private int detachOne(RelationEdge edge, String mainPk, String targetPk) {
        mapper = initMapperByMapperClass(edge.getTargetMapperClass());
        Object child = mapper.selectByPrimaryKey(targetPk);
        if (child == null) {
            return 0;
        }
        Object currentMainPk = ReflectUtil.getFieldValue(child, edge.getMainProperty());
        if (currentMainPk == null || !currentMainPk.toString().equals(mainPk)) {
            return 0;
        }
        ReflectUtil.setFieldValue(child, edge.getMainProperty(), null);
        ((BaseDO) child).setUpdated(new Date());
        return mapper.updateByPrimaryKey(child);
    }

    /**
     * 按 pk 取主实体, 不存在时报业务异常
     */
    @SuppressWarnings("unchecked")
    private T requireMainByPk(String pk) {
        if (StringUtils.isBlank(pk)) {
            throw buildRecordNotFoundException(pk);
        }
        mapper = initMainMapper();
        Object row = mapper.selectByPrimaryKey(pk);
        if (row == null) {
            throw buildRecordNotFoundException(pk);
        }
        return (T) ReflectUtil.cloneObj(row, modelClass);
    }

    /**
     * 取一条可写的关系边, 取不到说明字段名不对或这个关系不可写
     */
    private RelationEdge requireWritableEdge(String relation) {
        RelationEdge edge = relationGraph.writableEdgeOf(modelClass, relation);
        if (edge == null) {
            throw buildRelationNotWritableException(relation);
        }
        return edge;
    }

    /**
     * 把接口层的入参(对象或数组)转成 DO
     */
    private BaseDO toDO(Object payload, Class<?> doClass) {
        if (payload instanceof Collection<?> collection) {
            for (Object item : collection) {
                return toDO(item, doClass);
            }
            return null;
        }
        if (payload instanceof BaseDO baseDO && doClass.isInstance(baseDO)) {
            return baseDO;
        }
        if (payload == null) {
            return null;
        }
        return (BaseDO) JSON.parseObject(JSON.toJSONString(payload), doClass);
    }

    /**
     * 把接口层的入参(对象或数组)转成 DO 列表
     */
    private List<Object> toDOList(Object payload, Class<?> doClass) {
        List<Object> result = new ArrayList<>();
        if (payload == null) {
            return result;
        }
        if (payload instanceof Collection<?> collection) {
            for (Object item : collection) {
                BaseDO child = toDO(item, doClass);
                if (child != null) {
                    result.add(child);
                }
            }
            return result;
        }
        BaseDO single = toDO(payload, doClass);
        if (single != null) {
            result.add(single);
        }
        return result;
    }

    /**
     * 保存实体中的一对一关系
     *
     * @param model 主实体
     * @param field 需要保存的字段
     * @return 保存后的主实体
     */
    @Override
    public T saveOneToOneRelation(T model, Field field) {
        Object currentFieldValue = ReflectUtil.getFieldValue(model, field.getName());
        saveOneToOneByEdge(model, relationGraph.edgeOf(modelClass, field.getName()), (BaseDO) currentFieldValue);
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
    public T saveOneToManyRelation(T model, Field field) {
        List currentFieldValue = (List) ReflectUtil.getFieldValue(model, field.getName());
        saveOneToManyByEdge(model, relationGraph.edgeOf(modelClass, field.getName()), currentFieldValue);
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
    public T saveManyToManyRelation(T model, Field field) {
        List currentFieldValue = (List) ReflectUtil.getFieldValue(model, field.getName());
        saveManyToManyByEdge(model, relationGraph.edgeOf(modelClass, field.getName()), currentFieldValue);
        return model;
    }

    /**
     * 保存多对多关系: 按目标 pk 做增量对比
     * <p>
     * 本次传入里没有的目标, 关系行会被删掉; 关系描述数据(course 之类)只在本次显式传了才覆盖.
     * 目标对象没有 pk 时, 先把它本身存出来拿到 pk, 再建关系 —— 前端可以在树里直接新建目标.
     *
     * @param model 主实体
     * @param edge  关系边
     * @param items 本次传入的目标对象列表
     */
    private void saveManyToManyByEdge(T model, RelationEdge edge, List<Object> items) {
        String javaMainFieldName = edge.getMainProperty();
        String javaTargetFieldName = edge.getForeignProperty();
        // 必须用局部变量: 循环里 saveChildDO 会重新给成员 mapper 赋值, 继续用成员变量会拿错 Mapper
        Mapper relationMapper = initMapperByMapperClass(edge.getRelationMapperClass());
        mapper = relationMapper;
        Condition condition = new Condition(edge.getRelationDOClass());
        condition.createCriteria().andEqualTo(javaMainFieldName, model.getPk());

        // 先取出已有的关系记录, 之后按目标pk做增量对比.
        // 老实现是整批删光再重建, 关系表上的描述字段(course 等)会随之变成 NULL, 这里必须保留.
        Map<String, List<Object>> existingRelationsByTargetPk = new LinkedHashMap<>();
        List<Object> existingRelations = relationMapper.selectByCondition(condition);
        if (existingRelations != null) {
            for (Object existingRelation : existingRelations) {
                Object existingTargetPk = ReflectUtil.getFieldValue(existingRelation, javaTargetFieldName);
                if (existingTargetPk != null) {
                    existingRelationsByTargetPk.computeIfAbsent(existingTargetPk.toString(), k -> new ArrayList<>()).add(existingRelation);
                }
            }
        }

        Field relationDataField = null;
        if (items != null && !items.isEmpty()) {
            relationDataField = ReflectUtil.getRelationDataField(items.get(0).getClass(), edge.getRelationDOClass());
        }
        List<Object> safeItems = items == null ? new ArrayList<>() : items;
        for (Object currentRelationListItem : safeItems) {
            BaseDO target = (BaseDO) currentRelationListItem;
            if (StringUtils.isBlank(target.getPk())) {
                // 目标对象是本次新建的: 先存出 pk, 再建关系
                saveChildDO(target, edge.getTargetMapperClass());
            }
            String currentTargetPk = target.getPk();
            if (StringUtils.isBlank(currentTargetPk)) {
                log.warn("多对多关系的目标对象保存后仍然没有 pk, 已跳过: {}.{}", modelClass.getSimpleName(), edge.getFieldName());
                continue;
            }
            Object currentRelationDO = null;
            if (relationDataField != null) {
                currentRelationDO = ReflectUtil.getFieldValue(currentRelationListItem, relationDataField.getName());
            }
            List<Object> existingRelationList = existingRelationsByTargetPk.remove(currentTargetPk);
            if (existingRelationList != null && !existingRelationList.isEmpty()) {
                // 关系已存在: 保留原记录(含 pk 和描述字段), 只有本次显式传了关系数据时才覆盖.
                Object existingRelation = existingRelationList.get(0);
                if (currentRelationDO != null) {
                    ((BaseDO) currentRelationDO).setPk(((BaseDO) existingRelation).getPk());
                    ((BaseDO) currentRelationDO).setCreated(null);
                    ((BaseDO) currentRelationDO).setUpdated(new Date());
                    ReflectUtil.setFieldValue(currentRelationDO, javaMainFieldName, model.getPk());
                    ReflectUtil.setFieldValue(currentRelationDO, javaTargetFieldName, currentTargetPk);
                    relationMapper.updateByPrimaryKeySelective(currentRelationDO);
                    ((BaseDO) currentRelationDO).setPk(null);
                }
                continue;
            }
            // 关系不存在: 新建
            if (currentRelationDO == null) {
                try {
                    currentRelationDO = edge.getRelationDOClass().getDeclaredConstructor().newInstance();
                } catch (ReflectiveOperationException e) {
                    throw new ServiceException("创建关系对象失败: " + edge.getRelationDOClass().getSimpleName(), e);
                }
            }
            ((BaseDO) currentRelationDO).setPk(UUID.randomUUID().toString());
            ReflectUtil.setFieldValue(currentRelationDO, javaMainFieldName, model.getPk());
            ReflectUtil.setFieldValue(currentRelationDO, javaTargetFieldName, currentTargetPk);
            ((BaseDO) currentRelationDO).setCreated(new Date());
            ((BaseDO) currentRelationDO).setUpdated(new Date());
            relationMapper.insert(currentRelationDO);
            ((BaseDO) currentRelationDO).setPk(null);
        }

        // 剩下的都是本次传入中已移除的目标(含同一目标的重复关系记录), 只删这些.
        for (List<Object> obsoleteRelations : existingRelationsByTargetPk.values()) {
            for (Object obsoleteRelation : obsoleteRelations) {
                relationMapper.deleteByPrimaryKey(((BaseDO) obsoleteRelation).getPk());
            }
        }
    }

    /**
     * 解除一层关系, 只断关系不删实体
     * 一对多 / 一对一(外键在子表): 把子表上的外键清空
     * 多对多: 删掉中间表里挂在本实体上的关系行
     * 一对一(外键在本表): 主表更新时已经写成 NULL, 这里不用处理
     *
     * @param model      主实体
     * @param field      关系字段
     * @param annotation 关系字段上的注解
     */
    private void clearRelation(T model, Field field, RelationData annotation) {
        if (annotation.isManyToMany()) {
            mapper = initMapperByMapperClass(annotation.relationDOMapperClass());
            Condition condition = new Condition(annotation.relationDOClass());
            condition.createCriteria().andEqualTo(annotation.mainProperty(), model.getPk());
            int deleted = mapper.deleteByCondition(condition);
            log.debug("解除多对多关系: {}.{} pk={} 删除关系行 {} 条",
                    modelClass.getSimpleName(), field.getName(), model.getPk(), deleted);
            return;
        }
        if (StringUtils.isBlank(annotation.mainProperty())) {
            // 一对一且外键在本表, 已随主表更新写成 NULL
            return;
        }
        int detached = detachChildren(annotation.baseDOMapperClass(), annotation.baseDOClass(),
                annotation.mainProperty(), model.getPk());
        log.debug("解除子表外键: {}.{} pk={} 解除 {} 条",
                modelClass.getSimpleName(), field.getName(), model.getPk(), detached);
    }

    /**
     * 把子表里指向主实体的外键置为 NULL(只断关系, 不删行)
     * tk.mybatis 的 selective 更新会跳过 null 列, 写不进 NULL;
     * 所以先整行取出来, 只改外键列, 再按主键整行写回, 其他列不会被冲掉.
     *
     * @param mapperClass       子表的 Mapper 类型
     * @param baseDOClass       子表的 DO 类型
     * @param foreignKeyField   子表上指向主实体的字段
     * @param mainPk            主实体主键
     * @return 被摘掉外键的行数
     */
    private int detachChildren(Class<?> mapperClass, Class<?> baseDOClass, String foreignKeyField, Object mainPk) {
        mapper = initMapperByMapperClass(mapperClass);
        Condition condition = new Condition(baseDOClass);
        condition.createCriteria().andEqualTo(foreignKeyField, mainPk);
        List children = mapper.selectByCondition(condition);
        int detached = 0;
        if (children == null) {
            return 0;
        }
        for (Object child : children) {
            Object currentForeignKey = ReflectUtil.getFieldValue(child, foreignKeyField);
            if (currentForeignKey == null || StringUtils.isBlank(currentForeignKey.toString())) {
                continue;
            }
            ReflectUtil.setFieldValue(child, foreignKeyField, null);
            if (child instanceof BaseDO) {
                ((BaseDO) child).setUpdated(new Date());
            }
            mapper.updateByPrimaryKey(child);
            detached++;
        }
        return detached;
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
    public T loadManyToManyRelation(T model, Field field, Condition condition) {
        RelationData fieldRelationDataAnnotation = field.getDeclaredAnnotation(RelationData.class);
        mapper = initMapperByMapperClass(fieldRelationDataAnnotation.relationDOMapperClass());
        String javaMainFieldName = fieldRelationDataAnnotation.mainProperty();
        Object result = null;
        Condition relationCondition = new Condition(fieldRelationDataAnnotation.relationDOClass());
        relationCondition.createCriteria().andEqualTo(javaMainFieldName, model.getPk());
        Object relationResults = mapper.selectByCondition(relationCondition);
        if (((List) relationResults).size() > 0) {
            List<String> targetPkList = new ArrayList<>();
            String javaTargetFieldName = fieldRelationDataAnnotation.foreignProperty();
            for (Object target : (List) relationResults) {
                targetPkList.add(Objects.requireNonNull(ReflectUtil.getFieldValue(target, javaTargetFieldName)).toString());
            }
            if (condition == null) {
                condition = new Condition(fieldRelationDataAnnotation.baseDOClass());
                condition.createCriteria();
            }
            condition.and().andIn(ProjectConstant.PRIMARY_KEY_FIELD_NAME, targetPkList);
            Class realSlaveDOClass = null;
            try {
                realSlaveDOClass = Class.forName(((ParameterizedType) field.getGenericType()).getActualTypeArguments()[0].getTypeName());
            } catch (ClassNotFoundException e) {
                e.printStackTrace();
            }
            assert realSlaveDOClass != null;
            if (realSlaveDOClass.isAnnotationPresent(LogicDelete.class)) {
                condition.and().andNotEqualTo(ProjectConstant.TOMSTONED_FIELD, true).orIsNull(ProjectConstant.TOMSTONED_FIELD);
            }
            mapper = initMapperByMapperClass(fieldRelationDataAnnotation.baseDOMapperClass());

            result = mapper.selectByCondition(condition);
            Field relationDataField = ReflectUtil.getRelationDataField(realSlaveDOClass, fieldRelationDataAnnotation.relationDOClass());
            if (relationDataField != null) {
                result = fillRelationData(field, relationDataField, realSlaveDOClass, (List) relationResults, (List) result);
            }
        }
        ReflectUtil.setFieldValue(model, field.getName(), result);
        return model;
    }

    /**
     * 取实体注释模型
     *
     * @return 带注释的实体模型
     */
    @Override
    public SortedMap<String,Object> getSchema() {
        SortedMap<String, Object> mainMap = new TreeMap<>();
        Schema ann = modelClass.getAnnotation(Schema.class);
        if (ann != null) {
            mainMap.put(modelClass.getSimpleName() + " (" + ann.description() + ")", genExample(modelClass, true));
        } else {
            mainMap.put(modelClass.getSimpleName(), genExample(modelClass, true));
        }

        return mainMap;
    }

    @Override
    public T save(T model) {
        mapper = initMainMapper();
        if (StringUtils.isBlank(model.getPk())) {
            model.setPk(UUID.randomUUID().toString());
            model.setCreated(new Date());
            mapper.insertSelective(model);
        } else {
            model.setUpdated(new Date());
            mapper.updateByPrimaryKeySelective(model);
        }
        return model;
    }

    @Override
    public List<T> save(List<T> models) {
        mapper = initMainMapper();
        List<T> insertList = new ArrayList<>();
        List<T> updateList = new ArrayList<>();
        for (T item : models) {
            item.setUpdated(new Date());
            if (StringUtils.isBlank(item.getPk())) {
                item.setPk(UUID.randomUUID().toString());
                // todo:如果有逻辑删除时, 需要增加逻辑删除的默认值
                insertList.add(item);
            } else {
                updateList.add(item);
            }
        }
        List<T> retList = new ArrayList<>();
        for (T model : updateList) {
            retList.add(this.save(model));
        }
        mapper.insertList(insertList);
        retList.addAll(insertList);
        return retList;
    }

    @Override
    public boolean deleteById(String id) {
        mapper = initMainMapper();
        mapper.deleteByPrimaryKey(id);
        return true;
    }

    @Override
    public boolean deleteByIds(String ids) {
        mapper = initMainMapper();
        mapper.deleteByIds(ids);
        return true;
    }

    @Override
    public T update(T model) {
        mapper = initMainMapper();
        model.setUpdated(new Date());
        mapper.updateByPrimaryKeySelective(model);
        return model;
    }

    @Override
    public T findById(String id) {
        mapper = initMainMapper();
        return (T) mapper.selectByPrimaryKey(id);
    }

    @Override
    public T findBy(String fieldName, Object value) throws TooManyResultsException {
        mapper = initMainMapper();
        try {
            T model = modelClass.newInstance();
            Field field = modelClass.getDeclaredField(fieldName);
            field.setAccessible(true);
            field.set(model, value);
            return (T) mapper.selectOne(model);
        } catch (ReflectiveOperationException e) {
            throw new ServiceException(e.getMessage(), e);
        }
    }

    @Override
    public List<T> findByIds(String ids) {
        mapper = initMainMapper();
        return mapper.selectByIds(ids);
    }

    @Override
    public List<T> findByCondition(Condition condition) {
        mapper = initMainMapper();
        return mapper.selectByCondition(condition);
    }

    @Override
    public List<T> findAll() {
        mapper = initMainMapper();
        return mapper.selectAll();
    }

    @Override
    public int deleteByCondition(Condition condition) {
        mapper = initMainMapper();
        return mapper.deleteByCondition(condition);
    }

    @Override
    public int getCountByCondition(String conditionString, String conditionRaw) {
        Condition condition = new Condition(this.modelBaseDOClass);
        Condition.Criteria criteria = condition.createCriteria();
        String rawCondition = normalizeRawCondition(conditionRaw);
        if (rawCondition != null) {
            log.info("原始条件计数[{}]: {}", modelClass.getSimpleName(), rawCondition);
            criteria.andCondition(toRawWhereFragment(rawCondition));
        } else if (StringUtils.isNotBlank(conditionString)) {
            conditionQueryBuilder.applyTo(criteria, modelClass, conditionString);
        }
        try {
            return getCountByCondition(condition);
        } catch (RuntimeException e) {
            if (rawCondition != null) {
                throw buildRawConditionException(rawCondition, e);
            }
            throw e;
        }
    }

    /**
     * 根据条件取数量
     *
     * @param condition condition对象
     * @return 符合条件的数量
     */
    @Override
    public int getCountByCondition(Condition condition) {
        mapper = initMainMapper();
        return mapper.selectCountByCondition(condition);
    }

    /**
     * 自定义取数据的方法, 该方法会在挂完关系之后执行
     * 以满足自定义数据结构的需求
     *
     * @param model 已经查询到的实体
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
     * false: 不继续保存
     *
     * @param model 自定义数据模型
     * @return 是否继续使用save方法进行保存
     */
    @Override
    public boolean beforeSaveModel(T model) {
        // 默认继续走通用的保存流程; 子类若需完全自定义存储, 覆盖此方法并返回 false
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

    /**
     * 按DO的名称创建Condition条件对象
     *
     * @param simpleNameOfDO DO类短名称
     * @return 对应此DO的条件对象
     */
    private Condition initConditionBySimpleDOName(String simpleNameOfDO) {
        Condition condition = null;
        try {
            condition = new Condition(Class.forName(ProjectConstant.MODEL_PACKAGE + "." + simpleNameOfDO));
        } catch (ClassNotFoundException e) {
            e.printStackTrace();
        }
        return condition;
    }

    private Condition getConditionFromConditionString(Class baseDOClass, String conditionString) {
        Condition condition = new Condition(baseDOClass);
        condition.createCriteria();
        if (StringUtils.isNotBlank(conditionString)) {
            condition.and().andCondition(getDBConditionString(conditionString));
        }
        return condition;
    }

    private Condition getConditionByFieldAndConditionString(Field field, String conditionString) {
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
        // 复用 NameUtil 的实现: 保留单引号内的原始内容, 并做基本的注入校验
        return NameUtil.transToDBCondition(condition);
    }

    /**
     * 归一化前端传来的原生SQL条件片段
     * 空白视为未传; 去掉首尾空白和尾部多余的分号, 其余内容原样保留
     *
     * @param conditionRaw 原生SQL条件片段
     * @return 可用的片段, 未传时返回 null
     */
    private String normalizeRawCondition(String conditionRaw) {
        if (StringUtils.isBlank(conditionRaw)) {
            return null;
        }
        String raw = conditionRaw.trim();
        while (raw.endsWith(";")) {
            raw = raw.substring(0, raw.length() - 1).trim();
        }
        return raw.isEmpty() ? null : raw;
    }

    /**
     * 把原生片段包成可直接交给 Example 的 where 片段
     * 必须整体加括号: 片段内部可能自带 or, 不包的话会跟框架拼出来的 and 按 SQL 优先级串成别的语义
     *
     * @param rawCondition 已归一化的原生片段
     * @return 包好括号的片段
     */
    private String toRawWhereFragment(String rawCondition) {
        return "(" + rawCondition + ")";
    }

    /**
     * 把原生条件片段的执行异常包成带片段原文的业务异常, 方便前端直接看到是哪段写错了
     *
     * @param rawCondition 已归一化的原生片段
     * @param cause        底层异常
     * @return 带明确信息的业务异常
     */
    private ServiceException buildRawConditionException(String rawCondition, Exception cause) {
        log.error("原始条件执行失败[{}]: {}", rawCondition, cause.getMessage(), cause);
        SysServiceException exceptionDO = new SysServiceException();
        exceptionDO.setCode(400);
        exceptionDO.setTitle("原始条件执行失败");
        exceptionDO.setMessage("条件片段: " + rawCondition);
        exceptionDO.setReason(cause.getMessage());
        exceptionDO.setSuggest("片段里请使用数据库表名和列名(如 test_clazz.name), 字符串值用单引号包裹");
        return new ServiceException(exceptionDO);
    }

    /**
     * 构造"关系不可写"的业务异常(字段不存在 / 是关系描述数据 / 用法不对)
     *
     * @param relation 关系字段名
     * @return 对应的业务异常
     */
    private ServiceException buildRelationNotWritableException(String relation) {
        log.info("关系不可操作: {} relation={}", modelClass.getSimpleName(), relation);
        SysServiceException exceptionDO = new SysServiceException();
        exceptionDO.setCode(100015);
        exceptionDO.setTitle("关系不可操作");
        exceptionDO.setMessage(modelClass.getSimpleName() + " 上没有可写的关系字段: " + relation);
        exceptionDO.setReason("只有声明了 @RelationData 的实体关系支持定点挂载/解除, 关系描述数据不能用这个接口");
        exceptionDO.setSuggest("检查字段名拼写; 关系描述数据请随关系一起提交, 或用 PATCH /{pk}/{relation}/{targetPk} 更新");
        return new ServiceException(exceptionDO);
    }

    /**
     * 构造"要修改的记录不存在"的业务异常
     * PUT 是全量修改, 传进来的 pk 必须是库里已有的; 更新影响 0 行时用它把问题显式报出去
     *
     * @param mainPk 传入的主键
     * @return 对应的业务异常
     */
    private ServiceException buildRecordNotFoundException(String mainPk) {
        log.info("写操作未命中记录: {} pk={}", modelClass.getSimpleName(), mainPk);
        SysServiceException exceptionDO = new SysServiceException();
        exceptionDO.setCode(100014);
        exceptionDO.setTitle("要修改的记录不存在");
        exceptionDO.setMessage(modelClass.getSimpleName() + " pk=" + mainPk);
        exceptionDO.setReason("PUT/PATCH 都是在改已有记录, 传入的 pk 必须对应一条已存在的数据");
        exceptionDO.setSuggest("确认 pk 是否正确; 需要新建请用 POST, 或使用不带 pk 的 PUT");
        return new ServiceException(exceptionDO);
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
     * @param realSlaveDOClass  真实的关系实体类型(包含Map<String,Object>的真正的Model类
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
