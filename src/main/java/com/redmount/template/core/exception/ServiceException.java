package com.redmount.template.core.exception;

import com.redmount.template.system.model.SysServiceException;
import lombok.Data;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.Map;

/**
 * 服务（业务）异常如“ 账号或密码错误 ”，该异常只做INFO级别的日志记录 @see WebMvcConfigurer
 *
 * @author 朱峰
 * @date 2018年11月9日
 */
@Data
@Service
public class ServiceException extends RuntimeException {
    Logger logger = LoggerFactory.getLogger(ServiceException.class);
    private SysServiceException exception;

    public ServiceException() {
    }

    public ServiceException(int code) {
        super("业务异常:" + code);
        this.exception = ERROR_MAP.get(code);
        if (this.exception == null) {
            // 码表里没有登记的码也要给出可读信息, 否则前端只能看到"未知异常", 无法定位
            SysServiceException fallback = new SysServiceException();
            fallback.setCode(code);
            fallback.setTitle("业务处理失败");
            fallback.setMessage("未登记的业务异常码: " + code);
            fallback.setReason("sys_service_exception 表中缺少该异常码的定义");
            fallback.setSuggest("请在后端补充该异常码的标题、原因与处理建议");
            this.exception = fallback;
        }
    }

    public ServiceException(SysServiceException serviceExceptionDO) {
        super("业务异常:" + serviceExceptionDO.getCode());
        this.exception = serviceExceptionDO;
    }

    public ServiceException(String message) {
        super(message);
    }

    public ServiceException(String message, Throwable cause) {
        super(message, cause);
    }

    public final static Map<Integer, SysServiceException> ERROR_MAP = new HashMap<Integer, SysServiceException>();

}
