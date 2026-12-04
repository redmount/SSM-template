package com.redmount.template.core.relation;

import java.lang.reflect.Field;

/**
 * 关系图上的一条边.
 * <p>
 * 一个 Model 上每个带 @RelationData 的字段, 在关系图里就是一条边:
 * 它描述"这个字段指向哪张表、谁持外键、走不走中间表、目标有没有 Model"。
 * 读写两侧都从这里取信息, 不再各自去读注解、各自去猜。
 *
 * @author 朱峰
 * @date 2026年12月4日
 */
public class RelationEdge {

    /**
     * 字段名(小驼峰)
     */
    private final String fieldName;

    /**
     * 字段本身
     */
    private final Field field;

    /**
     * 基数类型
     */
    private final RelationCardinality cardinality;

    /**
     * 主表在这个关系里对应的字段(一对一从表持外键、一对多、多对多时有效)
     */
    private final String mainProperty;

    /**
     * 子表在这个关系里对应的字段(一对一主表持外键、多对多时有效)
     */
    private final String foreignProperty;

    /**
     * 目标端的 DO 类型
     */
    private final Class<?> targetDOClass;

    /**
     * 目标端的 Mapper 类型
     */
    private final Class<?> targetMapperClass;

    /**
     * 中间表 DO 类型, 仅多对多有效
     */
    private final Class<?> relationDOClass;

    /**
     * 中间表 Mapper 类型, 仅多对多有效
     */
    private final Class<?> relationMapperClass;

    /**
     * 目标端的 Model 类型, 目标没有 Model 时为 null
     */
    private final Class<?> targetModelClass;

    public RelationEdge(String fieldName, Field field, RelationCardinality cardinality,
                        String mainProperty, String foreignProperty,
                        Class<?> targetDOClass, Class<?> targetMapperClass,
                        Class<?> relationDOClass, Class<?> relationMapperClass,
                        Class<?> targetModelClass) {
        this.fieldName = fieldName;
        this.field = field;
        this.cardinality = cardinality;
        this.mainProperty = mainProperty;
        this.foreignProperty = foreignProperty;
        this.targetDOClass = targetDOClass;
        this.targetMapperClass = targetMapperClass;
        this.relationDOClass = relationDOClass;
        this.relationMapperClass = relationMapperClass;
        this.targetModelClass = targetModelClass;
    }

    public String getFieldName() {
        return fieldName;
    }

    public Field getField() {
        return field;
    }

    public RelationCardinality getCardinality() {
        return cardinality;
    }

    public String getMainProperty() {
        return mainProperty;
    }

    public String getForeignProperty() {
        return foreignProperty;
    }

    public Class<?> getTargetDOClass() {
        return targetDOClass;
    }

    public Class<?> getTargetMapperClass() {
        return targetMapperClass;
    }

    public Class<?> getRelationDOClass() {
        return relationDOClass;
    }

    public Class<?> getRelationMapperClass() {
        return relationMapperClass;
    }

    public Class<?> getTargetModelClass() {
        return targetModelClass;
    }

    /**
     * 是否有目标端的 Model 可以继续往下展开/保存
     *
     * @return 目标有 Model 返回 true
     */
    public boolean hasTargetModel() {
        return targetModelClass != null;
    }

    /**
     * 是否是可写的关系(关系描述数据不是独立可写的关系)
     *
     * @return 可写返回 true
     */
    public boolean isWritable() {
        return cardinality != RelationCardinality.RELATION_DATA;
    }

    public boolean isCollection() {
        return cardinality == RelationCardinality.ONE_TO_MANY
                || cardinality == RelationCardinality.MANY_TO_MANY;
    }
}