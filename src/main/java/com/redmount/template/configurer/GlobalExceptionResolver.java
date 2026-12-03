package com.redmount.template.configurer;

import com.alibaba.fastjson2.JSON;
import com.redmount.template.core.Result;
import com.redmount.template.core.ResultCode;
import com.redmount.template.core.exception.AuthorizationException;
import com.redmount.template.core.exception.ServiceException;
import com.redmount.template.util.RequestUtil;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.NoHandlerFoundException;

import java.io.IOException;

/**
 * 统一异常处理
 * <p>
 * 原先通过 WebMvcConfigurationSupport#configureHandlerExceptionResolvers 注册,
 * 现改为独立的 HandlerExceptionResolver Bean, Spring Boot 会自动将其并入异常处理链。
 *
 * @author 朱峰
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class GlobalExceptionResolver implements HandlerExceptionResolver {

    private final Logger logger = LoggerFactory.getLogger(GlobalExceptionResolver.class);

    /**
     * 当前的运行模式
     */
    @Value("${spring.profiles.active}")
    private String env;

    @Override
    public ModelAndView resolveException(HttpServletRequest request, HttpServletResponse response,
                                         Object handler, Exception e) {
        // Spring 内置的客户端错误异常(405 方法不支持 / 415 媒体类型 / 400 参数类型不匹配或绑定失败等)
        // 一律交回默认的异常处理器, 否则会被下面的通用分支包装成 500, 前端据状态码判断错误类型会失真。
        // 注意: Spring 7 的 MethodArgumentTypeMismatchException 只继承 TypeMismatchException, 并未实现 ErrorResponse,
        // 因此需要一并判断 TypeMismatchException / BindException。
        if (!(e instanceof org.springframework.web.servlet.resource.NoResourceFoundException)
                && (e instanceof org.springframework.web.ErrorResponse
                || e instanceof org.springframework.beans.TypeMismatchException
                || e instanceof org.springframework.validation.BindException)) {
            return null;
        }
        logger.info("------------------------异常开始------------------------");
        logger.info("地址:" + request.getRequestURI());
        logger.info("地址栏参数:" + request.getQueryString());
        logger.info("请求方式:" + request.getMethod());
        logger.info("Header:" + RequestUtil.getHeaderStringFromRequest(request));
        logger.info("请求IP:" + RequestUtil.getIpAddress(request));
        Result result = new Result();
        if (e instanceof ServiceException) {
            //业务失败的异常，如“账号或密码错误”
            result.setCode(ResultCode.SERVICE_EXCEPTION)
                    .setException(((ServiceException) e).getException())
                    .setData(null);
            logger.info(JSON.toJSONString(((ServiceException) e).getException()));
            // 如果返回的业务异常有值,则在message里输入此值
            if (((ServiceException) e).getException() != null) {
                result.setMessage(((ServiceException) e).getException().getTitle());
            } else {
                result.setMessage("未知异常");
            }
            logger.info(e.getMessage());
        } else if (e instanceof AuthorizationException) {
            result.setCode(ResultCode.UNAUTHORIZED).setMessage(e.getMessage());
        } else if (e instanceof NoHandlerFoundException
                || e instanceof org.springframework.web.servlet.resource.NoResourceFoundException) {
            // Spring 6.1+ 找不到静态资源/处理器时抛 NoResourceFoundException(继承自 ServletException),
            // 必须放在 ServletException 分支之前, 否则会退化成一 400
            result.setCode(ResultCode.NOT_FOUND).setMessage("接口 [" + request.getRequestURI() + "] 不存在");
        } else if (e instanceof ServletException) {
            result.setCode(ResultCode.FAIL).setMessage(e.getMessage()).setData(e.getStackTrace());
        } else {
            result.setCode(ResultCode.INTERNAL_SERVER_ERROR).setMessage("接口 [" + request.getRequestURI() + "] 内部错误：【" + e.getMessage() + "】，请联系管理员");
            String message;
            if (handler instanceof HandlerMethod) {
                HandlerMethod handlerMethod = (HandlerMethod) handler;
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
    }

    private void responseResult(HttpServletResponse response, Result result) {
        response.setCharacterEncoding("UTF-8");
        response.setHeader("Content-type", "application/json;charset=UTF-8");
        response.setStatus(result.getCode());
        try {
            response.getWriter().write(JSON.toJSONString(result));
        } catch (IOException ex) {
            logger.error(ex.getMessage());
        }
    }
}