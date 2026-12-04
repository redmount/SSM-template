package com.redmount.template.configurer;

import com.redmount.template.core.annotation.Token;
import com.redmount.template.core.auth.TokenContext;
import com.redmount.template.core.exception.AuthorizationException;
import com.redmount.template.util.JwtUtil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.method.HandlerMethod;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 逐个方法标注 @Token 的鉴权行为
 */
class AuthenticationInterceptorTest {

    private final AuthenticationInterceptor interceptor = new AuthenticationInterceptor();

    private final MockHttpServletResponse response = new MockHttpServletResponse();

    private static final String SHARED_KEY = "unit-test-key-0123456789";

    @BeforeEach
    void setUp() {
        TokenContext.clear();
        new JwtUtil().setKey(SHARED_KEY);
        new JwtUtil().setExpireTime(3_600_000L);
    }

    @Test
    @DisplayName("没有标 @Token 的接口直接放行")
    void openWhenNotAnnotated() throws Exception {
        assertTrue(interceptor.preHandle(new MockHttpServletRequest("GET", "/class"), response, handler("open")));
        assertNull(TokenContext.get());
    }

    @Test
    @DisplayName("标了 @Token 且 token 合法时放行并写入上下文")
    void passWithValidToken() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/class");
        request.addHeader("token", JwtUtil.createJWT(new SampleUser()));
        assertTrue(interceptor.preHandle(request, response, handler("secured")));
        assertNotNull(TokenContext.get());
        assertEquals("u-1", TokenContext.get().get("userId"));

        // 请求结束后必须清理, 避免线程复用串号
        interceptor.afterCompletion(request, response, handler("secured"), null);
        assertNull(TokenContext.get());
    }

    @Test
    @DisplayName("Authorization: Bearer 形式同样可用")
    void passWithBearerHeader() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/class");
        request.addHeader("Authorization", "Bearer " + JwtUtil.createJWT(new SampleUser()));
        assertTrue(interceptor.preHandle(request, response, handler("secured")));
        assertNotNull(TokenContext.get());
    }

    @Test
    @DisplayName("缺 token 返回身份信息缺失")
    void rejectMissingToken() throws Exception {
        AuthorizationException e = assertThrows(AuthorizationException.class,
                () -> interceptor.preHandle(new MockHttpServletRequest("GET", "/class"), response, handler("secured")));
        assertEquals("身份信息缺失, 请在请求头 token 中携带 token", e.getMessage());
    }

    @Test
    @DisplayName("伪造 token 返回身份验证失败")
    void rejectTamperedToken() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/class");
        request.addHeader("token", "eyJhbGciOiJIUzI1NiJ9.eyJ1c2VySWQiOiJ1LTEifQ.forged");
        AuthorizationException e = assertThrows(AuthorizationException.class,
                () -> interceptor.preHandle(request, response, handler("secured")));
        assertEquals("身份验证失败", e.getMessage());
    }

    @Test
    @DisplayName("过期 token 返回身份信息过期")
    void rejectExpiredToken() throws Exception {
        new JwtUtil().setExpireTime(1L);
        String expired = JwtUtil.createJWT(new SampleUser());
        Thread.sleep(20);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/class");
        request.addHeader("token", expired);
        AuthorizationException e = assertThrows(AuthorizationException.class,
                () -> interceptor.preHandle(request, response, handler("secured")));
        assertEquals("身份信息过期", e.getMessage());
    }

    @Test
    @DisplayName("注解标在类上对整个 Controller 生效, 方法上的 @Token(false) 可单独放行")
    void classLevelAnnotation() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/class");
        assertThrows(AuthorizationException.class,
                () -> interceptor.preHandle(request, response, handler(SecuredController.class, "list")));

        // 同类里显式声明 @Token(false) 的方法不需要登录
        assertTrue(interceptor.preHandle(request, response, handler(SecuredController.class, "login")));
    }

    @Test
    @DisplayName("CORS 预检请求放行")
    void skipOptions() throws Exception {
        assertTrue(interceptor.preHandle(new MockHttpServletRequest("OPTIONS", "/class"), response, handler("secured")));
    }

    private HandlerMethod handler(String methodName) throws NoSuchMethodException {
        return handler(OpenController.class, methodName);
    }

    private HandlerMethod handler(Class<?> type, String methodName) throws NoSuchMethodException {
        Object bean;
        try {
            bean = type.getDeclaredConstructor().newInstance();
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        return new HandlerMethod(bean, type.getMethod(methodName));
    }

    /**
     * 没有任何鉴权注解的 Controller: 全部开放
     */
    static class OpenController {
        public void open() {
        }

        @Token
        public void secured() {
        }
    }

    /**
     * 类级注解: 默认全部要登录, 登录接口单独放行
     */
    @Token
    static class SecuredController {
        public void list() {
        }

        @Token(false)
        public void login() {
        }
    }

    static class SampleUser {
        private String userId = "u-1";
        private String name = "测试用户";

        public String getUserId() {
            return userId;
        }

        public String getName() {
            return name;
        }
    }
}