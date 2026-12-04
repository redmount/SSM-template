package com.redmount.template.core;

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
import com.redmount.template.core.relation.RelationLoader;
import com.redmount.template.core.relation.RelationWriteSupport;
import com.redmount.template.core.relation.RelationWriter;
import com.redmount.template.core.security.SqlGuard;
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
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.*;

public abstract class AbstractModelService<T extends BaseDO> implements ModelService<T> {

    private static final Logger log = LoggerFactory.getLogger(AbstractModelService.class);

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
     * 当前线程的保存深度, 跨 Service 递归时共享.
     * <p>
     * 只用来判断"是不是最外层调用"(root 才走 beforeSaveModel/afterSaveModel),
     * <b>不再用来限制嵌套层数</b>: 存多深由前端传的树决定, 框架不截断。
     * 前端递进来的是一棵有界的 JSON 树, 递归次数等于树的深度, 本身不会自我循环。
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
        Mapper mapper = initMainMapper();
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
            // 单条也走批量化实现(只有一个元素的批量), 与列表装载共用同一套语义
            relationLoader().loadOne(model, RelationPathNode.parse(relations));
        }
        return afterGetModel(model, relations);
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
        List<T> list = pageInfo.getList();
        if (list == null || list.isEmpty()) {
            return pageInfo;
        }
        if (StringUtils.isNotBlank(relations)) {
            // 批量装载: 每层关系只发一条 SQL, 不再对列表里的每条记录各查一次
            relationLoader().loadBatch(list, RelationPathNode.parse(relations));
        }
        List<Object> resultWithRelations = new ArrayList<>(list.size());
        for (T item : list) {
            resultWithRelations.add(afterGetModel(item, relations));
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
            Mapper mapper = (Mapper) sqlSession.getMapper(modelAnnotation.baseDOMapperClass());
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
                // 排序字段必须是实体上真实存在的属性, 杜绝把任意表达式拼进 order by
                example.setOrderByClause(SqlGuard.checkOrderBy(orderBy, modelClass));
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

            Mapper mapper = initMainMapper();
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
                if (forceWriteMainRow || relationWriteSupport().hasUpdatableColumn(model)) {
                    if (forceSaveNull) {
                        // PUT 是全量修改: 标量列按 body 写, 没传的写成 NULL, 不回填.
                        // 只把"关系字段没出现在 body 里"的一对一外键列补回原值, 免得改个名字把关系清掉。
                        restoreAbsentRelationKeys(model, mainPk);
                        // PUT 的语义是全量修改, pk 必须已存在. 一行也没改到说明这条记录不存在,
                        // 按业务异常报出去, 不能静默返回 200 让调用方以为改成功了.
                        if (mapper.updateByPrimaryKey(model) == 0) {
                            throw relationWriteSupport().recordNotFound(mainPk);
                        }
                    } else {
                        int updated = mapper.updateByPrimaryKeySelective(model);
                        // 一行也没改到: 记录不存在, 或者值本来就没变化(部分驱动把未变更也算 0).
                        // 用主键再确认一次, 真不存在就报业务异常, 不能让前端以为改成功了.
                        if (updated == 0 && mapper.selectByPrimaryKey(mainPk) == null) {
                            throw relationWriteSupport().recordNotFound(mainPk);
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
                        relationWriter().clearRelation(model, currentField, currentField.getAnnotation(RelationData.class));
                    }
                    continue;
                }
                relationWriter().saveRelationByEdge(model, edge, currentFieldValue);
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
        Mapper mapper = initMainMapper();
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
    /**
     * 真实删除单条数据
     *
     * @param pk PK
     * @return 删除的条数
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public int delAutomaticallyByPk(String pk) {
        Mapper mapper = initMapperByMapperClass(modelAnnotation.baseDOMapperClass());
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
        Mapper mapper = initMapperByMapperClass(annotation.baseDOMapperClass());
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
        relationLoader().loadOneToOne(List.of(model), field, fieldRelationDataAnnotation, condition);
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
        relationLoader().loadOneToMany(List.of(model), field, fieldAnnotation, condition);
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
     * 把目标挂到关系上(定点操作).
     * 不需要回传整个关系列表, 只动指定的目标, 其他关系不受影响。
     * <p>
     * 事务边界留在这里, 编排在 {@link com.redmount.template.core.relation.RelationWriter} 里:
     * 写路径拆出去之后, "一个请求一个事务"仍然只有这一处需要维护。
     *
     * @param pk       主实体主键
     * @param relation 关系字段名
     * @param payload  目标对象, 可以是单个对象或数组
     * @return 受影响的条数
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public int addRelation(String pk, String relation, Object payload) {
        return relationWriter().addRelation(pk, relation, payload);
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
        return relationWriter().removeRelation(pk, relation, targetPk);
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
        return relationWriter().updateRelationData(pk, relation, targetPk, payload);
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
        relationWriter().saveRelationByEdge(model, relationGraph.edgeOf(modelClass, field.getName()),
                (BaseDO) ReflectUtil.getFieldValue(model, field.getName()));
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
        relationWriter().saveRelationByEdge(model, relationGraph.edgeOf(modelClass, field.getName()),
                (List) ReflectUtil.getFieldValue(model, field.getName()));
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
        relationWriter().saveRelationByEdge(model, relationGraph.edgeOf(modelClass, field.getName()),
                (List) ReflectUtil.getFieldValue(model, field.getName()));
        return model;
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
        relationLoader().loadManyToMany(List.of(model), field, fieldRelationDataAnnotation, condition);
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
        Mapper mapper = initMainMapper();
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
        Mapper mapper = initMainMapper();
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
        Mapper mapper = initMainMapper();
        mapper.deleteByPrimaryKey(id);
        return true;
    }

    @Override
    public boolean deleteByIds(String ids) {
        Mapper mapper = initMainMapper();
        mapper.deleteByIds(ids);
        return true;
    }

    @Override
    public T update(T model) {
        Mapper mapper = initMainMapper();
        model.setUpdated(new Date());
        mapper.updateByPrimaryKeySelective(model);
        return model;
    }

    @Override
    public T findById(String id) {
        Mapper mapper = initMainMapper();
        return (T) mapper.selectByPrimaryKey(id);
    }

    @Override
    public T findBy(String fieldName, Object value) throws TooManyResultsException {
        Mapper mapper = initMainMapper();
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
        Mapper mapper = initMainMapper();
        return mapper.selectByIds(ids);
    }

    @Override
    public List<T> findByCondition(Condition condition) {
        Mapper mapper = initMainMapper();
        return mapper.selectByCondition(condition);
    }

    @Override
    public List<T> findAll() {
        Mapper mapper = initMainMapper();
        return mapper.selectAll();
    }

    @Override
    public int deleteByCondition(Condition condition) {
        Mapper mapper = initMainMapper();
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
        Mapper mapper = initMainMapper();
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
        if (raw.isEmpty()) {
            return null;
        }
        // 保留原生片段的能力, 但先过一遍恶意字符串检查(堆叠语句/注释/union/延时函数等)
        return SqlGuard.checkRawCondition(raw);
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
     * 关系装载器: 关系读取逻辑独立成一类, 避免 CRUD 与关系图遍历继续堆在同一个类里
     *
     * @return 当前实体的关系装载器
     */
    private RelationLoader relationLoader() {
        return new RelationLoader(modelClass, sqlSession);
    }

    /**
     * 关系写路径的底层工具箱: mapper 解析 / pk 生成 / 时间戳打点 / 载荷转换 / 摘外键
     *
     * @return 当前实体的写路径工具箱
     */
    private RelationWriteSupport relationWriteSupport() {
        return new RelationWriteSupport(modelClass, modelBaseDOClass, modelAnnotation.baseDOMapperClass(), sqlSession);
    }

    /**
     * 关系写路径的编排器: 保存 / 挂载 / 解除 / 更新关系描述数据.
     * <p>
     * 只负责"关系怎么编排", 事务与主表写仍然在本类, 详见 {@link RelationWriter} 的类注释。
     *
     * @return 当前实体的关系写路径编排器
     */
    private RelationWriter<T> relationWriter() {
        return new RelationWriter<>(modelClass, relationGraph, modelServiceRegistry, relationWriteSupport());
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
