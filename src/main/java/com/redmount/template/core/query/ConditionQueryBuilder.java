package com.redmount.template.core.query;

import com.redmount.template.core.BaseDO;
import com.redmount.template.core.Mapper;
import com.redmount.template.core.ProjectConstant;
import com.redmount.template.core.annotation.RelationData;
import com.redmount.template.core.exception.ServiceException;
import com.redmount.template.util.ReflectUtil;
import org.apache.commons.lang3.StringUtils;
import org.apache.ibatis.session.SqlSession;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import tk.mybatis.mapper.entity.Condition;
import tk.mybatis.mapper.entity.Example;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

/**
 * 把条件原子翻译成 tk.mybatis 的结构化条件.
 * <p>
 * 主表字段条件直接用 andEqualTo / andLike / andIn 等方法落地;
 * 带关系的条件(adviser.name / teachers.name / students.name)则按
 * "先查关联表拿到命中的pk, 再回主表做 IN / NOT IN" 的两阶段方式实现,
 * 全程不生成 SQL 文本, 值也不参与拼接, 因此不存在注入面.
 * <p>
 * 负向运算符(!= / not like / not in)统一按"整体不含"解释:
 * 先按正向运算符查出命中的关联对象, 再对主表 NOT IN,
 * 即"没有姓李的老师", 而不是"存在一个不姓李的老师".
 *
 * @author 朱峰
 */
@Component
public class ConditionQueryBuilder {

    /**
     * 永远不可能命中的主键值, 用于把"正向条件但关联集合为空"表达成恒假
     */
    private static final String NO_MATCH_PK = "\u0000__condition_no_match__";

    @Autowired
    private SqlSession sqlSession;

    @Autowired
    private RelationModelRegistry relationModelRegistry;

    /**
     * 把条件字符串应用到 tk.mybatis 的 Criteria 上
     *
     * @param criteria        目标条件
     * @param modelClass      当前查询的 Model 类
     * @param conditionString 条件字符串
     */
    public void applyTo(Example.Criteria criteria, Class<?> modelClass, String conditionString) {
        List<ConditionAtom> atoms = ConditionParser.parse(conditionString);
        for (ConditionAtom atom : atoms) {
            if (atom.isRelationPath()) {
                applyRelationAtom(criteria, modelClass, atom);
            } else {
                applyScalarAtom(criteria, modelClass, atom.getScalarProperty(), atom.getOperator(), atom.getValues());
            }
        }
    }

    /**
     * 主表字段条件
     *
     * @param criteria   目标条件
     * @param ownerClass 字段所属类
     * @param property   属性名(小驼峰)
     * @param operator   运算符
     * @param values     值
     */
    private void applyScalarAtom(Example.Criteria criteria, Class<?> ownerClass, String property,
                                 ConditionAtom.Operator operator, List<String> values) {
        if (!ReflectUtil.containsProperty(ownerClass, property)) {
            // 这里拼错的是字段名, 不是关系路径, 用 100018 才能给出对得上的提示
            throw new ServiceException(100018);
        }
        String value = values == null || values.isEmpty() ? null : values.get(0);
        switch (operator) {
            case EQ:
                criteria.andEqualTo(property, value);
                break;
            case NE:
                criteria.andNotEqualTo(property, value);
                break;
            case GT:
                criteria.andGreaterThan(property, value);
                break;
            case GE:
                criteria.andGreaterThanOrEqualTo(property, value);
                break;
            case LT:
                criteria.andLessThan(property, value);
                break;
            case LE:
                criteria.andLessThanOrEqualTo(property, value);
                break;
            case LIKE:
                criteria.andLike(property, value);
                break;
            case NOT_LIKE:
                criteria.andNotLike(property, value);
                break;
            case IN:
                criteria.andIn(property, values);
                break;
            case NOT_IN:
                criteria.andNotIn(property, values);
                break;
            default:
                throw new ServiceException(100011);
        }
    }

    /**
     * 带关系路径的条件
     *
     * @param criteria   目标条件
     * @param modelClass 当前查询的 Model 类
     * @param atom       条件原子
     */
    private void applyRelationAtom(Example.Criteria criteria, Class<?> modelClass, ConditionAtom atom) {
        List<Hop> hops = buildHops(modelClass, atom);
        List<String> pks = resolveMainPks(hops, atom);
        if (pks.isEmpty()) {
            // 正向条件却没有任何关联对象命中: 恒假; 负向条件: 与不存在的集合无关, 恒真
            if (!atom.isNegative()) {
                criteria.andEqualTo(ProjectConstant.PRIMARY_KEY_FIELD_NAME, NO_MATCH_PK);
            }
            return;
        }
        if (atom.isNegative()) {
            criteria.andNotIn(ProjectConstant.PRIMARY_KEY_FIELD_NAME, pks);
        } else {
            criteria.andIn(ProjectConstant.PRIMARY_KEY_FIELD_NAME, pks);
        }
    }

    /**
     * 把关系路径解析成一条 "关系字段 -> 目标DO" 的链
     *
     * @param modelClass 起始 Model 类
     * @param atom       条件原子
     * @return 关系链
     */
    private List<Hop> buildHops(Class<?> modelClass, ConditionAtom atom) {
        List<Hop> hops = new ArrayList<>();
        Class<?> cell = modelClass;
        for (String segment : atom.getRelationSegments()) {
            Field field = ReflectUtil.getField(cell, segment);
            if (field == null) {
                throw new ServiceException(100010);
            }
            RelationData annotation = field.getAnnotation(RelationData.class);
            if (annotation == null || annotation.isRelation() || annotation.baseDOClass() == Object.class) {
                throw new ServiceException(100010);
            }
            Class<?> ownerDO = hops.isEmpty() ? baseDOOf(modelClass) : hops.get(hops.size() - 1).targetDO;
            hops.add(new Hop(annotation, ownerDO, annotation.baseDOClass()));
            Class<?> nextModel = relationModelRegistry.getModel(annotation.baseDOClass());
            cell = nextModel != null ? nextModel : annotation.baseDOClass();
        }
        Hop last = hops.get(hops.size() - 1);
        if (!ReflectUtil.containsProperty(last.targetDO, atom.getScalarProperty())) {
            throw new ServiceException(100018);
        }
        return hops;
    }

    /**
     * 自底向上把关联对象的主键收敛成主表主键集合
     *
     * @param hops 关系链
     * @param atom 条件原子
     * @return 主表主键集合
     */
    private List<String> resolveMainPks(List<Hop> hops, ConditionAtom atom) {
        Hop last = hops.get(hops.size() - 1);
        Condition targetCondition = new Condition(last.targetDO);
        Example.Criteria targetCriteria = targetCondition.createCriteria();
        applyScalarAtom(targetCriteria, last.targetDO, atom.getScalarProperty(),
                atom.toPositiveOperator(), atom.getValues());
        List<String> pks = new ArrayList<>();
        for (Object row : mapperOf(last.annotation.baseDOMapperClass()).selectByCondition(targetCondition)) {
            addDistinct(pks, ((BaseDO) row).getPk());
        }
        for (int i = hops.size() - 1; i >= 0 && !pks.isEmpty(); i--) {
            pks = toOwnerPks(hops.get(i), pks);
        }
        return pks;
    }

    /**
     * 从 "目标DO主键集合" 反查 "关系持有方DO主键集合"
     *
     * @param hop       一段关系
     * @param targetPks 目标DO主键集合
     * @return 持有方主键集合
     */
    private List<String> toOwnerPks(Hop hop, List<String> targetPks) {
        List<String> ownerPks = new ArrayList<>();
        if (hop.annotation.isManyToMany()) {
            // 多对多: 中间表里按外键查主键
            Condition relationCondition = new Condition(hop.annotation.relationDOClass());
            relationCondition.createCriteria().andIn(hop.annotation.foreignProperty(), targetPks);
            for (Object row : mapperOf(hop.annotation.relationDOMapperClass()).selectByCondition(relationCondition)) {
                addDistinct(ownerPks, asString(ReflectUtil.getFieldValue(row, hop.annotation.mainProperty())));
            }
            return ownerPks;
        }
        if (StringUtils.isNotBlank(hop.annotation.mainProperty())) {
            // 一对多/一对一(子表记录主表pk): 用目标主键查子表, 取它记录的主表pk
            Condition childCondition = new Condition(hop.targetDO);
            childCondition.createCriteria().andIn(ProjectConstant.PRIMARY_KEY_FIELD_NAME, targetPks);
            for (Object row : mapperOf(hop.annotation.baseDOMapperClass()).selectByCondition(childCondition)) {
                addDistinct(ownerPks, asString(ReflectUtil.getFieldValue(row, hop.annotation.mainProperty())));
            }
            return ownerPks;
        }
        if (StringUtils.isNotBlank(hop.annotation.foreignProperty())) {
            // 一对一(主表记录子表pk): 用目标主键作为外键值查主表
            Condition ownerCondition = new Condition(hop.ownerDO);
            ownerCondition.createCriteria().andIn(hop.annotation.foreignProperty(), targetPks);
            for (Object row : mapperOf(mapperClassOf(hop.ownerDO)).selectByCondition(ownerCondition)) {
                addDistinct(ownerPks, ((BaseDO) row).getPk());
            }
            return ownerPks;
        }
        throw new ServiceException(100010);
    }

    private void addDistinct(List<String> target, String value) {
        if (StringUtils.isBlank(value)) {
            return;
        }
        if (!target.contains(value)) {
            target.add(value);
        }
    }

    private String asString(Object value) {
        return value == null ? null : value.toString();
    }

    private Class<?> baseDOOf(Class<?> modelClass) {
        RelationData annotation = modelClass.getAnnotation(RelationData.class);
        if (annotation == null || annotation.baseDOClass() == Object.class) {
            throw new ServiceException(100010);
        }
        return annotation.baseDOClass();
    }

    private Class<?> mapperClassOf(Class<?> doClass) {
        RelationData annotation = doClass.getAnnotation(RelationData.class);
        if (annotation == null || annotation.baseDOMapperClass() == Object.class) {
            throw new ServiceException(100010);
        }
        return annotation.baseDOMapperClass();
    }

    private Mapper mapperOf(Class<?> mapperClass) {
        return (Mapper) sqlSession.getMapper(mapperClass);
    }

    /**
     * 一段关系: 关系注解 + 持有方DO + 目标DO
     */
    private static class Hop {
        private final RelationData annotation;
        private final Class<?> ownerDO;
        private final Class<?> targetDO;

        Hop(RelationData annotation, Class<?> ownerDO, Class<?> targetDO) {
            this.annotation = annotation;
            this.ownerDO = ownerDO;
            this.targetDO = targetDO;
        }
    }
}
