package com.redmount.template.core.auth;

import io.jsonwebtoken.Claims;

/**
 * 当前请求的登录信息.
 * <p>
 * 只有标了 {@code @Token} 的接口才会在拦截器里写入, 业务代码可以直接取:
 * <pre>
 * Claims claims = TokenContext.get();
 * String userId = TokenContext.getSubject();
 * </pre>
 * 值通过 ThreadLocal 保存, 请求结束(包括异常)时由拦截器清理, 不会串到下一个请求.
 *
 * @author 朱峰
 */
public final class TokenContext {

    private static final ThreadLocal<Claims> HOLDER = new ThreadLocal<>();

    private TokenContext() {
    }

    /**
     * 由鉴权拦截器写入, 业务代码不要调用
     *
     * @param claims 解析后的 token 载荷
     */
    public static void set(Claims claims) {
        HOLDER.set(claims);
    }

    /**
     * @return 当前请求的 token 载荷, 未登录或接口未标注 @Token 时返回 null
     */
    public static Claims get() {
        return HOLDER.get();
    }

    /**
     * @return 当前 token 的 subject; 注意 createJWT 目前把 subject 写成了项目名,
     * 业务标识请从 {@link #get()} 的 claims 里按字段名取
     */
    public static String getSubject() {
        Claims claims = HOLDER.get();
        return claims == null ? null : claims.getSubject();
    }

    /**
     * 由鉴权拦截器在请求结束时调用
     */
    public static void clear() {
        HOLDER.remove();
    }
}