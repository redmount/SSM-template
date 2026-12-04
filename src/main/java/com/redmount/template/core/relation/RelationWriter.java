package com.redmount.template.core.relation;

import com.redmount.template.core.BaseDO;
import com.redmount.template.core.ModelService;
import com.redmount.template.core.ProjectConstant;
import com.redmount.template.core.annotation.RelationData;
import com.redmount.template.core.exception.ServiceException;
import com.redmount.template.util.ReflectUtil;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.redmount.template.core.Mapper;
import tk.mybatis.mapper.entity.Condition;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 关系写路径的唯一入口: 保存 / 挂载 / 解除 / 更新关系描述数据.
 * <p>
 * 从 {@code AbstractModelService} 拆出来的原因不是"文件太长", 而是这三类变更理由互相踩:
 * 主表字段怎么写成 SQL、关系怎么编排、一对多/多对多的差集怎么算。改多对多不该动到主表逻辑,
 * 加一种关系也不该让 {@code saveAutomatically} 重新读一遍。
 * <p>
 * <b>边界约定(重要, 改动前先读):</b>
 * <ul>
 *   <li>本类<b>不管事务</b>。{@code @Transactional} 永远挂在 {@code AbstractModelService} 的公开方法上,
 *       这样"一次请求一个事务"的边界没有第二处需要维护, 也不会出现"某天被别处直接调就半截提交"。</li>
 *   <li>本类<b>不管主表</b>。主表的 insert / update / 全量覆盖 / 回填外键全在 Service 里,
 *       这里只拿到"已经落库、pk 已知"的主实体。</li>
 *   <li>本类<b>不做递归深度判断</b>。{@code SAVE_DEPTH} 与钩子仍然只在 Service 的
 *       {@code saveAutomatically} 里, 这里只负责把子对象交给它自己的 Service。</li>
 * </ul>
 * 无状态、按需 new(与 {@link RelationLoader} 一致), 不注册成 Spring Bean。
 *
 * @param <T> 主实体类型
 */
public class RelationWriter<T extends BaseDO> {

    private static final Logger log = LoggerFactory.getLogger(RelationWriter.class);

    private final Class<T> modelClass;
    private final RelationGraph relationGraph;
    private final ModelServiceRegistry modelServiceRegistry;
    private final RelationWriteSupport support;

    public RelationWriter(Class<T> modelClass,
                          RelationGraph relationGraph,
                          ModelServiceRegistry modelServiceRegistry,
                          RelationWriteSupport support) {
        this.modelClass = modelClass;
        this.relationGraph = relationGraph;
        this.modelServiceRegistry = modelServiceRegistry;
        this.support = support;
    }

    // ------------------------------------------------------------------ 保存(随主实体一起提交的关系)

    /**
     * 按关系图里的一条边来保存关系数据
     *
     * @param model 主实体(已落库)
     * @param edge  关系边
     * @param value 本次传入的关系值
     */
    @SuppressWarnings("unchecked")
    public void saveRelationByEdge(T model, RelationEdge edge, Object value) {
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
     * 外键在子表: 附表天然只有一行, 走"复用已有行 + 覆盖字段"的替换语义。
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
            saveOneToOneChildByEdge(model, edge, child);
        }
    }

    /**
     * 保存"外键在子表"的一对一关系.
     * <p>
     * 这类关系在库里天然只有一行(附表上一般还有唯一索引), 所以调用方不带 pk 时
     * 不能直接 insert, 否则第二次挂载就是唯一键冲突 -> 500001. 先把已有的那一行找出来复用,
     * 本次带来的字段再覆盖上去, 语义就是"替换这条扩展信息".
     *
     * @param model 主实体
     * @param edge  关系边
     * @param child 子对象
     */
    private void saveOneToOneChildByEdge(T model, RelationEdge edge, BaseDO child) {
        String foreignKeyField = edge.getMainProperty();
        ReflectUtil.setFieldValue(child, foreignKeyField, model.getPk());
        if (StringUtils.isBlank(child.getPk())) {
            Mapper mapper = support.mapperOf(edge.getTargetMapperClass());
            Condition condition = new Condition(edge.getTargetDOClass());
            condition.createCriteria().andEqualTo(foreignKeyField, model.getPk());
            List existing = mapper.selectByCondition(condition);
            if (existing != null && !existing.isEmpty()) {
                BaseDO existingChild = (BaseDO) existing.get(0);
                child.setPk(existingChild.getPk());
                child.setCreated(existingChild.getCreated());
            }
        }
        saveChildDO(child, edge.getTargetMapperClass());
    }

    /**
     * 保存一对多关系: 先和库里现有的子行做差集, 只写真正有变化的行.
     * <p>
     * 老做法是"先把父下所有子行的外键摘空, 再把传入的重新挂上", 列表没变也要写 2N 次
     * (N 次整行写回 + N 次选择性更新), 1000 个子对象就是 2000+ 次 SQL, 而且整行写回
     * 会覆盖并发请求刚写的其他列.
     * <p>
     * 现在的规则:
     * <ul>
     *   <li>已在父名下, 且这次没带任何要写的字段/关系 -> 完全不碰数据库</li>
     *   <li>已在父名下, 但带了字段或子关系 -> 交给子对象自己的 Service 增量保存</li>
     *   <li>不在父名下(新对象或从别处挪过来) -> 保存并挂到父下</li>
     *   <li>原本在父名下、这次没出现的 -> 才摘掉外键</li>
     * </ul>
     *
     * @param model    主实体
     * @param edge     关系边
     * @param children 子对象列表
     */
    private void saveOneToManyByEdge(T model, RelationEdge edge, List<Object> children) {
        Class<?> childMapperClass = edge.getTargetMapperClass();
        String foreignKeyField = edge.getMainProperty();
        String mainPk = model.getPk();

        // 一次查询拿到父下现有的子行, 后面既不重复查, 也能据此算出要摘掉的行
        Mapper mapper = support.mapperOf(childMapperClass);
        Condition existingCondition = new Condition(edge.getTargetDOClass());
        existingCondition.createCriteria().andEqualTo(foreignKeyField, mainPk);
        List existingChildren = mapper.selectByCondition(existingCondition);
        Map<String, Object> existingByPk = new LinkedHashMap<>();
        if (existingChildren != null) {
            for (Object existingChild : existingChildren) {
                Object existingPk = ReflectUtil.getFieldValue(existingChild, ProjectConstant.PRIMARY_KEY_FIELD_NAME);
                if (existingPk != null) {
                    existingByPk.put(existingPk.toString(), existingChild);
                }
            }
        }

        Set<String> keptPks = new HashSet<>();
        List<Object> safeChildren = children == null ? new ArrayList<>() : children;
        for (Object item : safeChildren) {
            if (!(item instanceof BaseDO)) {
                continue;
            }
            BaseDO child = (BaseDO) item;
            String childPk = child.getPk();
            boolean alreadyOwned = childPk != null && existingByPk.containsKey(childPk);
            if (alreadyOwned) {
                keptPks.add(childPk);
            }

            // 父级挂载优先: 显式写在父的列表里, 就归父所有
            ReflectUtil.setFieldValue(child, foreignKeyField, mainPk);

            // 已经在父名下, 而且这次只带了 pk(没有字段也没有子关系): 一个字节都不用写
            if (alreadyOwned && !support.hasAnyContentToSave(child, foreignKeyField)) {
                continue;
            }

            saveChildDO(child, childMapperClass);

            // 允许环链之后, 子对象自己的关系可能把这个外键又改到别处(如 C1.students 里的学生自己带着 clazz=C3),
            // 保存完再校正一次
            Object currentValue = ReflectUtil.getFieldValue(child, foreignKeyField);
            if (!Objects.equals(currentValue, mainPk)) {
                ReflectUtil.setFieldValue(child, foreignKeyField, mainPk);
                Mapper childMapper = support.mapperOf(childMapperClass);
                childMapper.updateByPrimaryKeySelective(child);
            }
        }

        // 原本在父名下、这次没出现的, 才摘掉外键
        for (Map.Entry<String, Object> entry : existingByPk.entrySet()) {
            if (keptPks.contains(entry.getKey())) {
                continue;
            }
            Object staleChild = entry.getValue();
            ReflectUtil.setFieldValue(staleChild, foreignKeyField, null);
            if (staleChild instanceof BaseDO) {
                support.stampUpdate((BaseDO) staleChild);
            }
            mapper = support.mapperOf(childMapperClass);
            mapper.updateByPrimaryKey(staleChild);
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
        Mapper mapper = support.mapperOf(mapperClass);
        boolean isNew = StringUtils.isBlank(child.getPk());
        if (isNew) {
            support.stampInsert(child);
        } else {
            support.stampUpdate(child);
        }
        if (isNew) {
            mapper.insert(child);
        } else {
            mapper.updateByPrimaryKeySelective(child);
        }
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
        // 必须用局部变量: 循环里 saveChildDO 会重新取 mapper, 继续用成员变量会拿错 Mapper
        Mapper relationMapper = support.mapperOf(edge.getRelationMapperClass());
        Mapper mapper = relationMapper;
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
                currentRelationDO = newRelationDO(edge);
            }
            ((BaseDO) currentRelationDO).setPk(support.newPk());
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

    // ------------------------------------------------------------------ 定点操作(挂载 / 解除 / 描述数据)

    /**
     * 把目标挂到关系上
     *
     * @param pk       主实体主键
     * @param relation 关系字段名
     * @param payload  目标对象, 可以是单个对象或数组
     * @return 受影响的条数
     */
    public int addRelation(String pk, String relation, Object payload) {
        RelationEdge edge = requireWritableEdge(relation);
        T main = requireMainByPk(pk);
        switch (edge.getCardinality()) {
            case ONE_TO_ONE_MAIN_HOLDS_KEY: {
                BaseDO target = support.toDO(payload, edge.getTargetDOClass());
                saveChildDO(target, edge.getTargetMapperClass());
                ReflectUtil.setFieldValue(main, edge.getForeignProperty(), target.getPk());
                support.stampUpdate(main);
                Mapper mapper = support.mainMapper();
                return mapper.updateByPrimaryKeySelective(main);
            }
            case ONE_TO_ONE_CHILD_HOLDS_KEY: {
                // 一对一: 只取第一个目标, 已有的那一行复用, 语义是"替换这条扩展信息"
                List<Object> items = support.toDOList(payload, edge.getTargetDOClass());
                if (items.isEmpty() || !(items.get(0) instanceof BaseDO)) {
                    return 0;
                }
                saveOneToOneChildByEdge(main, edge, (BaseDO) items.get(0));
                return 1;
            }
            case ONE_TO_MANY: {
                List<Object> items = support.toDOList(payload, edge.getTargetDOClass());
                int count = 0;
                for (Object item : items) {
                    BaseDO child = (BaseDO) item;
                    ReflectUtil.setFieldValue(child, edge.getMainProperty(), main.getPk());
                    saveChildDO(child, edge.getTargetMapperClass());
                    count++;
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
                support.stampUpdate(main);
                Mapper mainMapper = support.mainMapper();
                return mainMapper.updateByPrimaryKey(main);
            }
            case ONE_TO_ONE_CHILD_HOLDS_KEY:
            case ONE_TO_MANY:
                return detachOne(edge, main.getPk(), targetPk);
            case MANY_TO_MANY: {
                Mapper mapper = support.mapperOf(edge.getRelationMapperClass());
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
    public int updateRelationData(String pk, String relation, String targetPk, Object payload) {
        RelationEdge edge = requireWritableEdge(relation);
        if (edge.getCardinality() != RelationCardinality.MANY_TO_MANY) {
            throw support.relationNotWritable(relation);
        }
        T main = requireMainByPk(pk);
        Mapper mapper = support.mapperOf(edge.getRelationMapperClass());
        Condition condition = new Condition(edge.getRelationDOClass());
        condition.createCriteria()
                .andEqualTo(edge.getMainProperty(), main.getPk())
                .andEqualTo(edge.getForeignProperty(), targetPk);
        List existing = mapper.selectByCondition(condition);
        if (existing == null || existing.isEmpty()) {
            throw support.relationNotWritable(relation);
        }
        Object relationDO = existing.get(0);
        BaseDO payloadDO = support.toDO(payload, edge.getRelationDOClass());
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
        support.stampUpdate((BaseDO) relationDO);
        return mapper.updateByPrimaryKeySelective(relationDO);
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
    public void clearRelation(T model, Field field, RelationData annotation) {
        if (annotation.isManyToMany()) {
            Mapper mapper = support.mapperOf(annotation.relationDOMapperClass());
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
        int detached = support.detachChildrenByForeignKey(annotation.baseDOMapperClass(), annotation.baseDOClass(),
                annotation.mainProperty(), model.getPk());
        log.debug("解除子表外键: {}.{} pk={} 解除 {} 条",
                modelClass.getSimpleName(), field.getName(), model.getPk(), detached);
    }

    // ------------------------------------------------------------------ 内部

    /**
     * 把目标挂到中间表上(已存在则更新关系描述数据)
     *
     * @param main    主实体
     * @param edge    关系边
     * @param payload 目标对象
     * @return 受影响的条数
     */
    private int attachManyToMany(T main, RelationEdge edge, Object payload) {
        List<Object> items = support.toDOList(payload, edge.getTargetDOClass());
        // 保留前端原始的载荷, 用来在转换丢失 Model 字段之后还能取到关系描述数据
        List<Object> rawItems = new ArrayList<>();
        if (payload instanceof List) {
            rawItems.addAll((List<?>) payload);
        } else if (payload != null) {
            rawItems.add(payload);
        }
        int count = 0;
        for (int index = 0; index < items.size(); index++) {
            BaseDO target = (BaseDO) items.get(index);
            if (StringUtils.isBlank(target.getPk())) {
                saveChildDO(target, edge.getTargetMapperClass());
            }
            if (StringUtils.isBlank(target.getPk())) {
                continue;
            }
            Object relationData = resolveRelationData(index, rawItems, target, edge);
            Mapper mapper = support.mapperOf(edge.getRelationMapperClass());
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
                    support.stampUpdate((BaseDO) relationDO);
                    mapper.updateByPrimaryKeySelective(relationDO);
                }
                count++;
                continue;
            }
            Object relationDO = newRelationDO(edge);
            ((BaseDO) relationDO).setPk(support.newPk());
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
            try {
                mapper.insert(relationDO);
            } catch (org.springframework.dao.DuplicateKeyException ignored) {
                // 并发挂载同一对目标时, 两个事务可能都在 select 阶段看到"还没有关系",
                // 后到的插入会被关系表上的唯一索引挡下来. 这等价于"已经挂上了", 当作成功处理.
                // 前提: 关系表必须有 (主表外键, 目标外键) 的唯一索引, 见 sql/ddl_fix_primary_keys_20261205.sql
            }
            count++;
        }
        return count;
    }

    /**
     * 从挂载载荷里解析关系描述数据.
     * <p>
     * 优先取目标对象自己带的描述字段(Model 上声明的那种), 取不到时回到前端原始载荷里找:
     * 既支持把描述字段平铺在同一个对象上, 也支持放在一个容器对象里(如 "course"/"courseData").
     *
     * @param index    当前目标对象在载荷中的下标
     * @param rawItems 前端原始载荷列表
     * @param target   转换后的目标 DO
     * @param edge     关系边
     * @return 关系描述数据, 没有返回 null
     */
    private Object resolveRelationData(int index, List<Object> rawItems, BaseDO target, RelationEdge edge) {
        Field relationDataField = ReflectUtil.getRelationDataField(target.getClass(), edge.getRelationDOClass());
        if (relationDataField != null) {
            Object value = ReflectUtil.getFieldValue(target, relationDataField.getName());
            if (value != null) {
                return value;
            }
        }
        Object raw = index < rawItems.size() ? rawItems.get(index) : null;
        if (!(raw instanceof Map)) {
            return null;
        }
        Map<?, ?> rawMap = (Map<?, ?>) raw;
        Object direct = relationDataFromMap(rawMap, edge);
        if (direct != null) {
            return direct;
        }
        for (Object value : rawMap.values()) {
            if (value instanceof Map) {
                Object nested = relationDataFromMap((Map<?, ?>) value, edge);
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    /**
     * 把一段 Map 载荷转成关系 DO, 只有带上业务内容时才认为有效
     *
     * @param source Map 载荷
     * @param edge   关系边
     * @return 关系 DO, 没有业务内容返回 null
     */
    private Object relationDataFromMap(Map<?, ?> source, RelationEdge edge) {
        Object relationDO = support.toDO(source, edge.getRelationDOClass());
        if (relationDO == null) {
            return null;
        }
        for (Field relationField : ReflectUtil.getFieldList(edge.getRelationDOClass())) {
            String fieldName = relationField.getName();
            if (ProjectConstant.PRIMARY_KEY_FIELD_NAME.equals(fieldName)
                    || ProjectConstant.CREATED_FIELD_NAME.equals(fieldName)
                    || ProjectConstant.UPDATED_FIELD_NAME.equals(fieldName)
                    || fieldName.equals(edge.getMainProperty())
                    || fieldName.equals(edge.getForeignProperty())) {
                continue;
            }
            if (ReflectUtil.getFieldValue(relationDO, fieldName) != null) {
                return relationDO;
            }
        }
        return null;
    }

    /**
     * 新建一个空的关系 DO
     */
    private Object newRelationDO(RelationEdge edge) {
        try {
            return edge.getRelationDOClass().getDeclaredConstructor().newInstance();
        } catch (ReflectiveOperationException e) {
            throw new ServiceException("创建关系对象失败: " + edge.getRelationDOClass().getSimpleName(), e);
        }
    }

    /**
     * 摘掉某一个子对象上的外键(只断这一个, 不碰同主实体下的其他子对象)
     */
    private int detachOne(RelationEdge edge, String mainPk, String targetPk) {
        Mapper mapper = support.mapperOf(edge.getTargetMapperClass());
        Object child = mapper.selectByPrimaryKey(targetPk);
        if (child == null) {
            return 0;
        }
        Object currentMainPk = ReflectUtil.getFieldValue(child, edge.getMainProperty());
        if (currentMainPk == null || !currentMainPk.toString().equals(mainPk)) {
            return 0;
        }
        ReflectUtil.setFieldValue(child, edge.getMainProperty(), null);
        support.stampUpdate((BaseDO) child);
        return mapper.updateByPrimaryKey(child);
    }

    /**
     * 按 pk 取主实体, 不存在时报业务异常
     */
    @SuppressWarnings("unchecked")
    private T requireMainByPk(String pk) {
        if (StringUtils.isBlank(pk)) {
            throw support.recordNotFound(pk);
        }
        Mapper mapper = support.mainMapper();
        Object row = mapper.selectByPrimaryKey(pk);
        if (row == null) {
            throw support.recordNotFound(pk);
        }
        return (T) ReflectUtil.cloneObj(row, modelClass);
    }

    /**
     * 取一条可写的关系边, 取不到说明字段名不对或这个关系不可写
     */
    private RelationEdge requireWritableEdge(String relation) {
        RelationEdge edge = relationGraph.writableEdgeOf(modelClass, relation);
        if (edge == null) {
            throw support.relationNotWritable(relation);
        }
        return edge;
    }
}
