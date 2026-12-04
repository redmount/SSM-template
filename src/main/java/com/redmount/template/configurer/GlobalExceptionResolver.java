package com.redmount.template.configurer;

import com.alibaba.fastjson2.JSON;
import com.redmount.template.core.Result;
import com.redmount.template.core.ResultCode;
import com.redmount.template.core.exception.AuthorizationException;
import com.redmount.template.core.exception.ServiceException;
import com.redmount.template.core.exception.TechnicalException;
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
        // 客户端错误(400/405/415)统一成和其他接口一致的 Result 结构.
        // 之前这类异常直接交回 Spring 默认处理器, 返回的是 {"timestamp","status","error","path"},
        // 和项目自己的 {"code","message","data"} 完全不是一回事, 前端需要写两套解析逻辑.
        if (e instanceof org.springframework.http.converter.HttpMessageNotReadableException) {
            return writeClientError(request, response, 400, "请求体不是合法的 JSON, 或字段类型不匹配");
        }
        if (e instanceof org.springframework.web.HttpRequestMethodNotSupportedException) {
            return writeClientError(request, response, 405, "接口 [" + request.getRequestURI() + "] 不支持 " + request.getMethod() + " 方法");
        }
        if (e instanceof org.springframework.web.HttpMediaTypeNotSupportedException) {
            return writeClientError(request, response, 415, "不支持的 Content-Type, 请使用 application/json");
        }
        if (e instanceof org.springframework.beans.TypeMismatchException
                || e instanceof org.springframework.validation.BindException) {
            return writeClientError(request, response, 400, "请求参数不合法: " + e.getMessage());
        }
        // 其余 Spring 内置的 ErrorResponse 仍交回默认处理链
        if (!(e instanceof org.springframework.web.servlet.resource.NoResourceFoundException)
                && e instanceof org.springframework.web.ErrorResponse) {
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
        } else if (e instanceof TechnicalException) {
            // 技术故障: 与 412 业务异常平级, HTTP 500 + 5xxxxx 段业务码
            TechnicalException technicalException = (TechnicalException) e;
            result.setCode(ResultCode.INTERNAL_SERVER_ERROR)
                    .setException(technicalException.getException())
                    .setMessage(technicalException.getException().getTitle())
                    .setData(null);
            logger.error("技术故障 code={}: {}", technicalException.getCode(), technicalException.getMessage(), e);
        } else if (e instanceof org.springframework.dao.DataAccessException) {
            // 没有被业务代码包装的数据库异常, 同样按技术故障返回, 不再退化成无结构的 500 错误页
            TechnicalException technicalException = TechnicalException.databaseFailure(e);
            result.setCode(ResultCode.INTERNAL_SERVER_ERROR)
                    .setException(technicalException.getException())
                    .setMessage(technicalException.getException().getTitle())
                    .setData(null);
            logger.error("技术故障(数据库) code={}: {}", technicalException.getCode(), technicalException.getMessage(), e);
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

    private ModelAndView writeClientError(HttpServletRequest request, HttpServletResponse response, int status, String message) {
        logger.warn("客户端请求错误 {} {} -> {}: {}", request.getMethod(), request.getRequestURI(), status, message);
        Result result = new Result();
        result.setCode(status);
        result.setMessage(message);
        responseResult(response, result);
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