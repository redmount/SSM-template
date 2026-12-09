package com.redmount.template.core.annotation;

import com.redmount.template.core.ModelService;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 表示此字段是否为关系数据容器
 */
@Target({ElementType.FIELD, ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
public @interface RelationData {
    Class baseDOClass() default Object.class;

    Class baseDOMapperClass() default Object.class;

    /**
     * 目标实体对应的 service
     * <p>
     * 填了之后, 关系装载会调这个 service 的 {@code listForRelationLoad} 取子实体,
     * 子类因此可以在"作为子实体出现"时定制取数行为;
     * 不填(默认)则退回直接调 {@code baseDOMapperClass} 查库。
     *
     * @return service 接口类型
     */
    Class<? extends ModelService> baseServiceClass() default ModelService.class;

    Class relationDOClass() default Object.class;

    Class relationDOMapperClass() default Object.class;

    String mainProperty() default "";

    String foreignProperty() default "";

    boolean isOneToMany() default false;

    boolean isRelation() default false;

    boolean isManyToMany() default false;
}
