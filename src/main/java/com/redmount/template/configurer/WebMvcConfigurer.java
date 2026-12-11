package com.redmount.template.configurer;

import com.redmount.template.core.Result;
import com.redmount.template.core.ResultCode;
import com.redmount.template.core.exception.AuthorizationException;
import com.redmount.template.core.exception.ServiceException;
import com.redmount.template.system.model.SysServiceException;
import com.redmount.template.util.JsonUtil;
import com.redmount.template.util.RequestUtil;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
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
import java.sql.SQLSyntaxErrorException;
import java.util.List;

/**
 * Spring MVC 配置
 * <p>
 * Spring Boot 4 下改为实现 {@link WebMvcConfigurer} 接口(而不是继承 WebMvcConfigurationSupport)，
 * 这样可以保留 Boot 对 MVC 的自动配置(包括 springdoc / Scalar 的静态资源映射)。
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
                //5xxxxx 号段是开发期错误, 对外按 500 返回; 其余业务异常仍是 412
                result.setCode(isDeveloperError(serviceException)
                                ? ResultCode.INTERNAL_SERVER_ERROR : ResultCode.SERVICE_EXCEPTION)
                        .setException(serviceException.getException())
                        .setData(null);
                logger.info(JsonUtil.toJson(serviceException.getException()));
                // 优先展示本次的具体原因, 没有再退回字典里的通用标题
                if (serviceException.getDetail() != null) {
                    result.setMessage(serviceException.getDetail());
                } else if (serviceException.getException() != null) {
                    result.setMessage(serviceException.getException().getTitle());
                } else {
                    result.setMessage("未知异常");
                }
                logger.info(e.getMessage());
            } else if (e instanceof AuthorizationException) {
                result.setCode(ResultCode.UNAUTHORIZED).setMessage(e.getMessage());
            } else if (e instanceof NoHandlerFoundException || e instanceof NoResourceFoundException) {
                result.setCode(ResultCode.NOT_FOUND).setMessage("接口 [" + request.getRequestURI() + "] 不存在");
            } else if (e instanceof MethodArgumentTypeMismatchException mismatch) {
                // 路径/查询参数类型不匹配(如 size=abc), 属于开发期错误 500003
                String required = mismatch.getRequiredType() == null
                        ? "目标类型" : mismatch.getRequiredType().getSimpleName();
                fillDeveloperError(result, 500003,
                        "参数 [" + mismatch.getName() + "] 的值 [" + mismatch.getValue()
                                + "] 无法转换为 " + required);
                logger.warn("参数类型不匹配", e);
            } else if (e instanceof HttpMessageNotReadableException) {
                // 请求体读不出来: 不是合法 JSON、字段类型对不上、少了引号...
                // 这是调用方输入的问题, 不是"服务端没预料到"的内部错误, 所以不套 500000 兜底,
                // 按 400 把解析器的原话返给前端(dev 下附带堆栈), 定位问题最快
                result.setCode(ResultCode.FAIL).setMessage(rootMessage(e));
                if ("dev".equals(env)) {
                    result.setData(e.getStackTrace());
                }
                logger.warn("请求体无法解析", e);
            } else if (e instanceof HttpRequestMethodNotSupportedException
                    || e instanceof HttpMediaTypeNotSupportedException) {
                // 请求方法/媒体类型用错(对只读接口发了 POST、Content-Type 不是 json 等),
                // 同样属于调用方错误, 原样告知, 不进业务异常体系
                result.setCode(ResultCode.FAIL).setMessage(e.getMessage());
                logger.warn("请求方法或媒体类型不支持", e);
            } else if (isSqlSyntaxError(e)) {
                // 列名/表名写错、order by 拼出了非法片段, 属于开发期错误 500001
                fillDeveloperError(result, 500001, rootMessage(e));
                logger.error("SQL 语法错误", e);
            } else if (e instanceof ServletException) {
                // 参数缺失/绑定失败之类的请求级异常(如 MissingServletRequestParameterException 继承了 ServletException),
                // 属于调用方用错了接口, 返回 400。堆栈只在 dev 返回, 生产环境不外泄内部实现细节
                result.setCode(ResultCode.FAIL).setMessage(e.getMessage());
                if ("dev".equals(env)) {
                    result.setData(e.getStackTrace());
                }
            } else {
                // 兜底: 连业务异常都不是(空指针、连接超时、第三方报错...).
                // 前端也要能拿到一个错误码, 不能只给 500 + exception: null,
                // 所以套一个保留码 500000, 文案仍然由字典表决定
                SysServiceException fallback = ServiceException.describe(
                        ServiceException.UNKNOWN_CODE,
                        e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
                result.setCode(ResultCode.INTERNAL_SERVER_ERROR)
                        .setException(fallback)
                        .setMessage("接口 [" + request.getRequestURI() + "] 内部错误：【" + e.getMessage() + "】，请联系管理员");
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

    /**
     * 是否是 5xxxxx 号段的开发期错误
     *
     * @param serviceException 业务异常
     * @return true 表示错误码落在 500000 号段
     */
    private boolean isDeveloperError(ServiceException serviceException) {
        return serviceException.getException() != null
                && serviceException.getException().getCode() != null
                && serviceException.getException().getCode() >= 500000;
    }

    /**
     * 按开发期错误码填返回值
     * <p>
     * HTTP 状态固定为 500, 具体的 5xxxxx 业务码放在 exception.code 里 ——
     * {@code response.setStatus()} 只接受 100~999, 六位数字放不进 HTTP 状态码。
     *
     * @param result 返回值
     * @param code   5xxxxx 号段的错误码
     * @param detail 具体原因
     */
    private void fillDeveloperError(Result result, int code, String detail) {
        ServiceException serviceException = new ServiceException(code, detail);
        result.setCode(ResultCode.INTERNAL_SERVER_ERROR)
                .setException(serviceException.getException())
                .setMessage(detail);
    }

    /**
     * 判断异常链里是否有 SQL 语法错误
     * <p>
     * 加了事务之后, 数据库异常可能被包在 TransactionSystemException 之类的外层异常里,
     * 所以要顺着 cause 往下找, 不能只看最外层类型。
     *
     * @param e 异常
     * @return true 表示是 SQL 语法/列名类错误
     */
    private boolean isSqlSyntaxError(Throwable e) {
        Throwable current = e;
        for (int depth = 0; current != null && depth < 10; depth++) {
            if (current instanceof BadSqlGrammarException
                    || current instanceof SQLSyntaxErrorException) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    /**
     * 取异常链最内层的 message, 截断后作为给开发人员的提示
     *
     * @param e 异常
     * @return 最内层的原因
     */
    private String rootMessage(Throwable e) {
        Throwable current = e;
        for (int depth = 0; current.getCause() != null && depth < 10; depth++) {
            current = current.getCause();
        }
        String message = current.getMessage();
        if (message == null) {
            message = current.getClass().getName();
        }
        return message.length() > 300 ? message.substring(0, 300) + "..." : message;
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