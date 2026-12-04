package com.redmount.template.configurer;

import com.redmount.template.core.annotation.Token;
import com.redmount.template.core.auth.TokenContext;
import com.redmount.template.core.exception.AuthorizationException;
import com.redmount.template.util.JwtUtil;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.ModelAndView;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.lang.reflect.Method;


/**
 * Token 鉴权拦截器.
 * <p>
 * 判定顺序: 方法上的 {@code @Token} -> 类上的 {@code @Token} -> 都没有则不校验.
 * 业务代码只需要在需要登录的 Controller 或方法上标 {@code @Token}.
 */
public class AuthenticationInterceptor implements HandlerInterceptor {

    /**
     * 携带 token 的请求头名称, 可通过 token.header 覆盖
     */
    @Value("${token.header:token}")
    private String tokenHeader = "token";

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        // 非方法处理器(静态资源等)直接放行
        if (!(handler instanceof HandlerMethod)) {
            return true;
        }
        // CORS 预检请求不带业务 token, 放行交给 CORS 处理, 否则浏览器会先收到 401
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            return true;
        }

        HandlerMethod handlerMethod = (HandlerMethod) handler;
        Token tokenAnnotation = resolveTokenAnnotation(handlerMethod);
        // 没有标注, 或显式 @Token(false), 都表示开放
        if (tokenAnnotation == null || !tokenAnnotation.value()) {
            return true;
        }

        String token = resolveToken(request);
        if (StringUtils.isBlank(token)) {
            throw new AuthorizationException("身份信息缺失, 请在请求头 " + tokenHeader + " 中携带 token");
        }
        try {
            Claims claims = JwtUtil.parseJWT(token);
            TokenContext.set(claims);
        } catch (ExpiredJwtException e) {
            throw new AuthorizationException("身份信息过期");
        } catch (Exception e) {
            throw new AuthorizationException("身份验证失败");
        }
        return true;
    }

    /**
     * 方法上的注解优先, 其次取类上的注解
     *
     * @param handlerMethod 当前处理器
     * @return 生效的注解, 没有返回 null
     */
    private Token resolveTokenAnnotation(HandlerMethod handlerMethod) {
        Method method = handlerMethod.getMethod();
        Token token = method.getAnnotation(Token.class);
        if (token != null) {
            return token;
        }
        return handlerMethod.getBeanType().getAnnotation(Token.class);
    }

    /**
     * 取 token: 优先业务约定的头, 其次标准的 Authorization: Bearer
     *
     * @param request 当前请求
     * @return token 原文, 没有返回 null
     */
    private String resolveToken(HttpServletRequest request) {
        String token = request.getHeader(tokenHeader);
        if (StringUtils.isBlank(token)) {
            token = request.getHeader("Authorization");
        }
        if (StringUtils.isBlank(token)) {
            return null;
        }
        token = token.trim();
        if (token.regionMatches(true, 0, "Bearer ", 0, 7)) {
            token = token.substring(7).trim();
        }
        return token;
    }

    @Override
    public void postHandle(HttpServletRequest httpServletRequest, HttpServletResponse httpServletResponse, Object o, ModelAndView modelAndView) {

    }

    @Override
    public void afterCompletion(HttpServletRequest httpServletRequest, HttpServletResponse httpServletResponse, Object o, Exception e) {
        // 线程池复用线程, 必须清理, 否则下一个请求可能读到上一个用户的 claims
        TokenContext.clear();
    }
}