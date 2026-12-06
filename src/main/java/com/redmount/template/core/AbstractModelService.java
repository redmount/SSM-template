package com.redmount.template.core;

import com.google.common.base.CaseFormat;
import com.mybatisflex.core.paginate.Page;
import com.mybatisflex.core.query.QueryWrapper;
import com.redmount.template.core.annotation.LogicDelete;
import com.redmount.template.core.annotation.RelationData;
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

import java.lang.reflect.Field;
import java.lang.reflect.ParameterizedType;
import java.util.*;

public abstract class AbstractModelService<T extends BaseDO> implements ModelService<T> {

    private Mapper mapper;

    @Autowired
    private SqlSession sqlSession;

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
     * @param page      带分页信息的主表列表
     * @param relations 关系数据
     * @return 带关系的实体列表
     */
    @Override
    public PageResult<T> listAutomaticallyWithRelations(PageResult<T> page, String relations) {
        List<T> resultWithRelations = new ArrayList<>();
        for (T item : page.getList()) {
            resultWithRelations.add(getAutomaticallyWithModel(item, relations));
        }
        page.setList(resultWithRelations);
        return page;
    }

    /**
     * 取符合条件的实体列表(不带关系)
     *
     * @param keywords  关键字
     * @param condition 条件
     * @param relations 关系数据
     * @param orderBy   排序
     * @return 带排序和条件的数据实体列表
     */
    @Override
    public PageResult<T> listAutomaticallyWithoutRelations(String keywords, String condition, String relations, String orderBy, int page, int size) {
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
            query.and("(" + NameUtil.transToDBCondition(condition) + ")");
        }
        if (modelClass.isAnnotationPresent(LogicDelete.class)) {
            query.and(logicDeleteCondition());
        }
        applyOrderBy(query, orderBy);
        Page<Object> resultPage = mapper.paginate(page, size, query);
        return PageResult.of(resultPage).map(item -> (T) ReflectUtil.cloneObj(item, modelClass));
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
        if (!beforeSaveModel(model)) {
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
                // 全字段更新, 等同于原 updateByPrimaryKey
                mapper.update(model, false);
            } else {
                // 忽略 null 字段更新, 等同于原 updateByPrimaryKeySelective
                mapper.update(model, true);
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
        mapper.update(model, true);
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
            return mapper.update(obj, true);
        }
        return mapper.deleteById(pk);
    }

    /**
     * 按条件删除
     *
     * @param conditionString 条件
     * @return 删除的条数
     */
    @Override
    public int delByConditionAutomatically(String conditionString) {
        RelationData annotation = modelClass.getAnnotation(RelationData.class);
        if (annotation == null) {
            throw new RuntimeException("没有找到" + modelClass.getName() + "对应的DO");
        }
        mapper = initMapperByMapperClass(annotation.baseDOMapperClass());
        QueryWrapper delCondition = QueryWrapper.create();
        if (StringUtils.isNotBlank(conditionString)) {
            delCondition.and(getDBConditionString(conditionString));
        }
        if (modelClass.isAnnotationPresent(LogicDelete.class)) {
            T model = null;
            try {
                model = modelClass.getDeclaredConstructor().newInstance();
            } catch (ReflectiveOperationException e) {
                e.printStackTrace();
            }
            ReflectUtil.setFieldValue(model, ProjectConstant.TOMSTONED_FIELD, true);
            return mapper.updateByQuery(model, true, delCondition);
        }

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
            if (field.getType().isAnnotationPresent(LogicDelete.class)) {
                condition.and(logicDeleteCondition());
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
            if (field.getType().isAnnotationPresent(LogicDelete.class)) {
                condition.and(logicDeleteCondition());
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
        if (field.getType().isAnnotationPresent(LogicDelete.class)) {
            condition.and(logicDeleteCondition());
        }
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
    public T saveOneToManyRelation(T model, Field field) {
        List currentFieldValue = (List) ReflectUtil.getFieldValue(model, field.getName());
        RelationData currentFieldRelationDataAnnotation = field.getAnnotation(RelationData.class);
        String javaMainFieldName = currentFieldRelationDataAnnotation.mainProperty();
        mapper = initMapperByMapperClass(currentFieldRelationDataAnnotation.baseDOMapperClass());
        QueryWrapper condition = QueryWrapper.create()
                .eq(column(javaMainFieldName), model.getPk());
        BaseDO childDOWithoutMainPk = null;
        try {
            childDOWithoutMainPk = (BaseDO) currentFieldRelationDataAnnotation.baseDOClass().getDeclaredConstructor().newInstance();
        } catch (ReflectiveOperationException e) {
            e.printStackTrace();
        }
        ReflectUtil.setFieldValue(childDOWithoutMainPk, javaMainFieldName, "");
        mapper.updateByQuery(childDOWithoutMainPk, true, condition);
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
            if (realSlaveDOClass.isAnnotationPresent(LogicDelete.class)) {
                condition.and(logicDeleteCondition());
            }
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

    @Override
    public T save(T model) {
        mapper = initMainMapper();
        if (StringUtils.isBlank(model.getPk())) {
            model.setPk(UUID.randomUUID().toString());
            model.setCreated(new Date());
            mapper.insert(model);
        } else {
            model.setUpdated(new Date());
            mapper.update(model, true);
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
        if (!insertList.isEmpty()) {
            mapper.insertBatch(insertList);
        }
        retList.addAll(insertList);
        return retList;
    }

    @Override
    public boolean deleteById(String id) {
        mapper = initMainMapper();
        mapper.deleteById(id);
        return true;
    }

    @Override
    public boolean deleteByIds(String ids) {
        mapper = initMainMapper();
        mapper.deleteBatchByIds(splitIds(ids));
        return true;
    }

    @Override
    public T update(T model) {
        mapper = initMainMapper();
        model.setUpdated(new Date());
        mapper.update(model, true);
        return model;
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
    public int deleteByCondition(QueryWrapper condition) {
        mapper = initMainMapper();
        return mapper.deleteByQuery(condition);
    }

    @Override
    public int getCountByCondition(String conditionString) {
        QueryWrapper condition = getConditionFromConditionString(this.modelBaseDOClass, conditionString);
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
     * 逻辑删除的过滤条件: 未删除 = 标记为空或不为 true
     *
     * @return SQL 片段
     */
    private String logicDeleteCondition() {
        return "(" + ProjectConstant.TOMSTONED_FIELD + " IS NULL OR " + ProjectConstant.TOMSTONED_FIELD + " = 0)";
    }

    /**
     * 应用排序参数, 支持 "updated desc" / "name asc, created desc" 形式
     *
     * @param query   查询包装器
     * @param orderBy 排序字符串
     */
    private void applyOrderBy(QueryWrapper query, String orderBy) {
        if (StringUtils.isBlank(orderBy)) {
            return;
        }
        for (String item : orderBy.split(",")) {
            String[] pair = item.trim().split("\\s+");
            if (pair.length == 0 || StringUtils.isBlank(pair[0])) {
                continue;
            }
            String columnName = column(pair[0].trim());
            boolean asc = pair.length < 2 || !"desc".equalsIgnoreCase(pair[1].trim());
            query.orderBy(columnName, asc);
        }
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