package com.redmount.template.core.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 实体标记注解: 表示这是"挂过关系"的实体
 * <p>
 * 标记本身不产生代码, 它承担两件事:
 * <ol>
 *     <li><b>声明语义</b>: 告诉阅读者(和后续的扫描逻辑)这是一个走关系装载的实体,
 *     它的相等性由 {@code BaseDO} 按主键决定, 而不是各字段逐个比较</li>
 *     <li><b>防漏标</b>: {@code AbstractModelService} 启动时会校验泛型实体是否带本注解,
 *     漏标直接启动失败, 不会出现"某个实体悄悄用回默认 equals"的情况</li>
 * </ol>
 * <p>
 * <b>为什么不把 Lombok 注解打包进来</b>: Lombok 只允许 {@code @Getter} / {@code @Setter} /
 * {@code @ToString} / {@code @EqualsAndHashCode} 标注在类、枚举或字段上,
 * 标注在注解类型上会直接编译失败。所以实体类上仍然需要显式写:
 * <pre>
 * &#64;RelationedEntity
 * &#64;Data
 * &#64;EqualsAndHashCode(callSuper = true, onlyExplicitlyIncluded = true)
 * public class StudentModel extends TestStudent {
 * </pre>
 * 其中 {@code onlyExplicitlyIncluded = true} 是关键: 它让 Lombok 只生成"转调父类"的
 * equals, 不再把本类字段拉进比较, 真正的规则只存在于 {@code BaseDO} 一处。
 *
 * @author 朱峰
 * @date 2026年12月8日
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface RelationedEntity {
}