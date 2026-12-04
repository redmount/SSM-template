package com.redmount.template.configurer;

import com.redmount.template.core.Result;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.webmvc.error.ErrorController;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 容器级错误的统一出口.
 * <p>
 * 没有匹配到处理器(404)、或者 Tomcat 自己产生的错误, 不会走 GlobalExceptionResolver,
 * 而是转发到 /error. Spring Boot 默认的 BasicErrorController 返回
 * {"timestamp","status","error","path"}, 和其他接口的 {"code","message","data"} 不是一套结构.
 * 这里接管 /error, 让所有出口都是统一的 Result.
 * <p>
 * Spring Boot 的 BasicErrorController 带 @ConditionalOnMissingBean(ErrorController.class),
 * 所以本类会被优先使用.
 *
 * @author 朱峰
 */
@RestController
public class AppErrorController implements ErrorController {

    @RequestMapping("${server.error.path:/error}")
    public ResponseEntity<Result> handleError(HttpServletRequest request) {
        Object statusAttr = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE);
        int status = statusAttr instanceof Integer ? (Integer) statusAttr : 500;

        Object uriAttr = request.getAttribute(RequestDispatcher.ERROR_REQUEST_URI);
        String uri = uriAttr == null ? request.getRequestURI() : uriAttr.toString();

        Result result = new Result();
        result.setCode(status);
        if (status == 404) {
            result.setMessage("接口 [" + uri + "] 不存在");
        } else if (status == 405) {
            result.setMessage("接口 [" + uri + "] 不支持该请求方法");
        } else if (status >= 500) {
            result.setMessage("接口 [" + uri + "] 内部错误，请联系管理员");
        } else {
            result.setMessage("请求无法处理");
        }
        return ResponseEntity.status(status).body(result);
    }
}