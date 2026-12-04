package com.redmount.template.core;

import com.github.pagehelper.PageHelper;
import com.github.pagehelper.PageInfo;
import com.redmount.template.core.annotation.LogicDelete;
import com.redmount.template.core.annotation.RelationData;
import com.redmount.template.core.annotation.Validate;
import com.redmount.template.core.exception.ServiceException;
import com.redmount.template.core.query.ConditionQueryBuilder;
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
import tk.mybatis.mapper.entity.Condition;
import tk.mybatis.mapper.entity.Example;

import java.lang.reflect.Field;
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
     * @param relations 关系数据
     * @return 已经挂上关系的实体模型
     */
    @Override
    public T getAutomaticallyWithModel(T model, String relations) {
        List<String> relationList = ReflectUtil.getFieldList(modelClass, relations);
        Field field;
        for (String relationString : relationList) {
            try {
                field = modelClass.getDeclaredField(relationString);
                RelationData fieldRelationDataAnnotation = field.getDeclaredAnnotation(RelationData.class);
                if (fieldRelationDataAnnotation == null) {
                    continue;
                }
                if (fieldRelationDataAnnotation.isOneToMany()) {
                    model = loadOneToManyRelation(model, field);
                } else if (fieldRelationDataAnnotation.isManyToMany()) {
                    model = loadManyToManyRelation(model, field);
                } else {
                    loadOneToOneRelation(model, field);
                }
            } catch (NoSuchFieldException e) {
                e.printStackTrace();
            }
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
     *
     * @param model 需要保存的数据,目前的限制是只保存表现层中的两层,带关系数据的,保存关系数据.再往下就不管了.
     * @return 保存之后的结果
     */
    @Override
    public T saveAutomatically(T model, boolean forceSaveNull) {
        validateModelToSave(model);
        if(!beforeSaveModel(model)){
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
            if (forceSaveNull) {
                mapper.updateByPrimaryKey(model);
            } else {
                mapper.updateByPrimaryKeySelective(model);
            }
        }
        relationFields = ReflectUtil.getRelationFields(model);
        for (Field currentField : relationFields) {
            currentFieldValue = ReflectUtil.getFieldValue(model, currentField.getName());
            if (currentFieldValue == null) {
                continue;
            }
            RelationData currentFieldRelationDataAnnotation = currentField.getAnnotation(RelationData.class);
            if (currentFieldRelationDataAnnotation == null) {
                continue;
            }
            if (currentFieldRelationDataAnnotation.isOneToMany()) {
                saveOneToManyRelation(model, currentField);
            } else if (currentFieldRelationDataAnnotation.isManyToMany()) {
                saveManyToManyRelation(model, currentField);
            } else {
                saveOneToOneRelation(model, currentField);
            }
        }
        mapper = initMainMapper();
        model.setUpdated(new Date());
        mapper.updateByPrimaryKeySelective(model);
        return afterSaveModel(model);
    }

    /**
     * 真实删除单条数据
     *
     * @param pk PK
     * @return 删除的条数
     */
    @Override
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
     * 保存实体中的一对一关系
     *
     * @param model 主实体
     * @param field 需要保存的字段
     * @return 保存后的主实体
     */
    @Override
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
                targetObject = (BaseDO) currentFieldRelationDataAnnotation.baseDOClass().newInstance();
                targetObject = ReflectUtil.cloneObj(currentFieldValue, targetObject.getClass());
            } catch (InstantiationException | IllegalAccessException e) {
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

                mapper.updateByPrimaryKeySelective(targetObject);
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
    public T saveOneToManyRelation(T model, Field field) {
        List currentFieldValue = (List) ReflectUtil.getFieldValue(model, field.getName());
        RelationData currentFieldRelationDataAnnotation = field.getAnnotation(RelationData.class);
        String javaMainFieldName = currentFieldRelationDataAnnotation.mainProperty();
        mapper = initMapperByMapperClass(currentFieldRelationDataAnnotation.baseDOMapperClass());
        Condition condition = new Condition(currentFieldRelationDataAnnotation.baseDOClass());
        condition.createCriteria().andEqualTo(javaMainFieldName, model.getPk());
        BaseDO childDOWithoutMainPk = null;
        try {
            childDOWithoutMainPk = (BaseDO) currentFieldRelationDataAnnotation.baseDOClass().newInstance();
        } catch (InstantiationException | IllegalAccessException e) {
            e.printStackTrace();
        }
        ReflectUtil.setFieldValue(childDOWithoutMainPk, javaMainFieldName, "");
        mapper.updateByConditionSelective(childDOWithoutMainPk, condition);
        assert currentFieldValue != null;
        for (Object currentItem : currentFieldValue) {
            BaseDO childDO = (BaseDO) currentItem;
            ReflectUtil.setFieldValue(currentItem, javaMainFieldName, model.getPk());
            childDO.setUpdated(new Date());
            if (StringUtils.isBlank(childDO.getPk())) {
                // 新子对象没有pk时直接补一个, 不再跳过, 否则前端必须先把子实体单独建好才能挂上关系
                childDO.setPk(UUID.randomUUID().toString());
                childDO.setCreated(new Date());
                mapper.insertSelective(currentItem);
            } else {
                mapper.updateByPrimaryKeySelective(currentItem);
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
    public T saveManyToManyRelation(T model, Field field) {
        String javaMainFieldName, javaTargetFieldName;
        RelationData currentFieldRelationDataAnnotation = field.getAnnotation(RelationData.class);
        mapper = initMapperByMapperClass(currentFieldRelationDataAnnotation.relationDOMapperClass());
        javaMainFieldName = currentFieldRelationDataAnnotation.mainProperty();
        javaTargetFieldName = currentFieldRelationDataAnnotation.foreignProperty();
        Condition condition = new Condition(currentFieldRelationDataAnnotation.relationDOClass());
        condition.createCriteria().andEqualTo(javaMainFieldName, model.getPk());

        // 先取出已有的关系记录, 之后按目标pk做增量对比.
        // 老实现是整批删光再重建, 关系表上的描述字段(course 等)会随之变成 NULL, 这里必须保留.
        Map<String, List<Object>> existingRelationsByTargetPk = new LinkedHashMap<>();
        List<Object> existingRelations = mapper.selectByCondition(condition);
        if (existingRelations != null) {
            for (Object existingRelation : existingRelations) {
                Object existingTargetPk = ReflectUtil.getFieldValue(existingRelation, javaTargetFieldName);
                if (existingTargetPk != null) {
                    existingRelationsByTargetPk.computeIfAbsent(existingTargetPk.toString(), k -> new ArrayList<>()).add(existingRelation);
                }
            }
        }

        Field relationDataField = null;
        try {
            relationDataField = ReflectUtil.getRelationDataField(Class.forName(((ParameterizedType) field.getGenericType()).getActualTypeArguments()[0].getTypeName()), currentFieldRelationDataAnnotation.relationDOClass());
        } catch (ClassNotFoundException e) {
            e.printStackTrace();
        }
        List currentFieldValue = (List) ReflectUtil.getFieldValue(model, field.getName());
        assert currentFieldValue != null;
        for (Object currentRelationListItem : currentFieldValue) {
            String currentTargetPk = ((BaseDO) currentRelationListItem).getPk();
            if (StringUtils.isBlank(currentTargetPk)) {
                System.out.println("多对多关系的目标对象没有pk");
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
                    mapper.updateByPrimaryKeySelective(currentRelationDO);
                    ((BaseDO) currentRelationDO).setPk(null);
                }
                continue;
            }
            // 关系不存在: 新建
            if (currentRelationDO == null) {
                try {
                    currentRelationDO = currentFieldRelationDataAnnotation.relationDOClass().newInstance();
                } catch (InstantiationException | IllegalAccessException e) {
                    e.printStackTrace();
                }
            }
            assert currentRelationDO != null;
            ((BaseDO) currentRelationDO).setPk(UUID.randomUUID().toString());
            ReflectUtil.setFieldValue(currentRelationDO, javaMainFieldName, model.getPk());
            ReflectUtil.setFieldValue(currentRelationDO, javaTargetFieldName, currentTargetPk);
            ((BaseDO) currentRelationDO).setCreated(new Date());
            ((BaseDO) currentRelationDO).setUpdated(new Date());
            mapper.insert(currentRelationDO);
            ((BaseDO) currentRelationDO).setPk(null);
        }

        // 剩下的都是本次传入中已移除的目标(含同一目标的重复关系记录), 只删这些.
        for (List<Object> obsoleteRelations : existingRelationsByTargetPk.values()) {
            for (Object obsoleteRelation : obsoleteRelations) {
                mapper.deleteByPrimaryKey(((BaseDO) obsoleteRelation).getPk());
            }
        }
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
