package com.redmount.template.core.annotation;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 标记需要登录才能访问的接口.
 * <p>
 * 可以标在方法上, 也可以标在 Controller 类上(整个 Controller 生效).
 * 方法上的注解优先于类上的注解, 所以可以用 {@code @Token(false)} 给某个方法单独放行.
 * <pre>
 * &#64;Token              // 需要登录
 * &#64;Token(false)       // 显式放行(常用于登录、健康检查)
 * </pre>
 * 请求头默认取 {@code token}, 也兼容标准的 {@code Authorization: Bearer xxx};
 * 头名称可通过 {@code token.header} 配置.
 *
 * @author 朱峰
 */
@Target({ElementType.METHOD, ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
public @interface Token {
    boolean value() default true;
}