package com.redmount.template.configurer;

import com.redmount.template.core.Result;
import com.redmount.template.core.ResultCode;
import com.redmount.template.core.exception.AuthorizationException;
import com.redmount.template.core.exception.ServiceException;
import com.redmount.template.util.JsonUtil;
import com.redmount.template.util.RequestUtil;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;

import java.io.IOException;
import java.util.List;

/**
 * Spring MVC 配置
 * <p>
 * Spring Boot 4 下改为实现 {@link WebMvcConfigurer} 接口(而不是继承 WebMvcConfigurationSupport)，
 * 这样可以保留 Boot 对 MVC 的自动配置(包括 springdoc 的 swagger-ui 资源映射)。
 * JSON 转换器不再自行注册，直接使用 Boot 自动配置的 Jackson 3。
 *
 * @author 朱峰
 */
@Configuration
public class WebMvcConfigurer implements org.springframework.web.servlet.config.annotation.WebMvcConfigurer {

    private final Logger logger = LoggerFactory.getLogger(WebMvcConfigurer.class);
    /**
     * 当前的运行模式
     */
    @Value("${spring.profiles.active}")
    private String env;

    /**
     * 统一异常处理
     *
     * @param exceptionResolvers 异常处理器
     */
    @Override
    public void configureHandlerExceptionResolvers(List<HandlerExceptionResolver> exceptionResolvers) {
        exceptionResolvers.add((request, response, handler, e) -> {
            logger.info("------------------------异常开始------------------------");
            logger.info("地址:" + request.getRequestURI());
            logger.info("地址栏参数:" + request.getQueryString());
            logger.info("请求方式:" + request.getMethod());
            logger.info("Header:" + RequestUtil.getHeaderStringFromRequest(request));
            // logger.info("Body:" + RequestUtil.getBodyStringFromRequest(request));
            logger.info("请求IP:" + RequestUtil.getIpAddress(request));
            Result result = new Result();
            if (e instanceof ServiceException serviceException) {
                //业务失败的异常，如“账号或密码错误”
                result.setCode(ResultCode.SERVICE_EXCEPTION)
                        .setException(serviceException.getException())
                        .setData(null);
                logger.info(JsonUtil.toJson(serviceException.getException()));
                // 如果返回的业务异常有值,则在message里输入此值
                if (serviceException.getException() != null) {
                    result.setMessage(serviceException.getException().getTitle());
                } else {
                    result.setMessage("未知异常");
                }
                logger.info(e.getMessage());
            } else if (e instanceof AuthorizationException) {
                result.setCode(ResultCode.UNAUTHORIZED).setMessage(e.getMessage());
            } else if (e instanceof NoHandlerFoundException || e instanceof NoResourceFoundException) {
                result.setCode(ResultCode.NOT_FOUND).setMessage("接口 [" + request.getRequestURI() + "] 不存在");
            } else if (e instanceof ServletException) {
                result.setCode(ResultCode.FAIL).setMessage(e.getMessage()).setData(e.getStackTrace());
            } else {
                result.setCode(ResultCode.INTERNAL_SERVER_ERROR).setMessage("接口 [" + request.getRequestURI() + "] 内部错误：【" + e.getMessage() + "】，请联系管理员");
                String message;
                if (handler instanceof HandlerMethod handlerMethod) {
                    message = String.format("接口 [%s] 出现异常，方法：%s.%s，异常摘要：%s",
                            request.getRequestURI(),
                            handlerMethod.getBean().getClass().getName(),
                            handlerMethod.getMethod().getName(),
                            e.toString());
                } else {
                    message = e.toString();
                }
                if ("dev".equals(env)) {
                    result.setData(e.getStackTrace());
                }
                logger.error(message, e);
            }
            responseResult(response, result);
            logger.info("------------------------异常结束------------------------");
            return new ModelAndView();
        });
    }

    /**
     * 解决跨域问题
     *
     * @param registry 跨域注册器
     */
    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/**")
                .allowedOrigins("*")
                .allowedMethods("GET", "HEAD", "POST", "PUT", "DELETE", "OPTIONS", "PATCH")
                .allowCredentials(false).maxAge(3600);
    }

    /**
     * 添加拦截器
     *
     * @param registry 拦截器注册器
     */
    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        if ("dev".equals(env)) {
            // dev模式下,绕过token验证
            registry.addInterceptor(authenticationInterceptor())
                    .addPathPatterns("/**");    // 拦截所有请求，通过判断是否有 @LoginRequired 注解 决定是否需要登录
        }
    }

    @Bean
    public AuthenticationInterceptor authenticationInterceptor() {
        return new AuthenticationInterceptor();
    }

    private void responseResult(HttpServletResponse response, Result result) {
        response.setCharacterEncoding("UTF-8");
        response.setHeader("Content-type", "application/json;charset=UTF-8");
        response.setStatus(result.getCode());
        try {
            response.getWriter().write(JsonUtil.toJson(result));
        } catch (IOException ex) {
            logger.error(ex.getMessage());
        }
    }
}