package com.redmount.template.core.relation;

/**
 * 关系的基数类型
 *
 * @author 朱峰
 * @date 2026年12月4日
 */
public enum RelationCardinality {
    /**
     * 一对一, 外键记在主表上(如 ClazzModel.adviser 的 adviserPk)
     */
    ONE_TO_ONE_MAIN_HOLDS_KEY,

    /**
     * 一对一, 外键记在子表上(如 ClazzModel.info 的 clazzPk)
     */
    ONE_TO_ONE_CHILD_HOLDS_KEY,

    /**
     * 一对多, 外键记在子表上
     */
    ONE_TO_MANY,

    /**
     * 多对多, 关系记在中间表上
     */
    MANY_TO_MANY,

    /**
     * 关系描述数据(如 ClazzModel.course), 不参与关系存取的编排
     */
    RELATION_DATA
}