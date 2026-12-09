package com.redmount.template.core;

import java.util.List;

/**
 * 关系装载的调用现场
 * <p>
 * 子实体被当作某个父实体的关系装载出来时, 通过这个上下文告诉 service:
 * 这次是谁在装载我、通过哪个关系字段、涉及哪些父主键。
 * <p>
 * 这样 service 在 {@link ModelService#listForRelationLoad} 里就能区分
 * "列表页的普通查询" 和 "被装载成子实体", 按场景决定要不要补字段、做权限过滤或者走缓存。
 *
 * @param parentType    发起装载的父实体类型, 如 {@code StudentModel}
 * @param relationField 父实体上的关系属性名, 如 {@code clazz}
 * @param parentKeys    这次装载涉及的键集合(父主键或外键值, 取决于关系形态)
 * @author 朱峰
 * @date 2026年12月10日
 */
public record RelationLoadContext(Class<?> parentType, String relationField, List<String> parentKeys) {
}