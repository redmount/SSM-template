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
 * <p>
 * {@link #ERROR_MAP} 由 {@code ExceptionDictionaryLoader} 在启动时从 {@code sys_service_exception}
 * 表加载, 抛异常时只写错误码, 文案统一维护在数据库里。
 *
 * @author 朱峰
 * @date 2018年11月9日
 */
@Data
@Service
public class ServiceException extends RuntimeException {
    Logger logger = LoggerFactory.getLogger(ServiceException.class);
    private SysServiceException exception;

    /**
     * 本次异常的细节说明, 用于覆盖字典里的通用文案
     */
    private String detail;

    public ServiceException() {
    }

    public ServiceException(int code) {
        super("业务异常:" + code);
        this.exception = ERROR_MAP.get(code);
    }

    /**
     * 按错误码抛出异常, 并补充具体原因
     * <p>
     * 字典里的 title 是"这类错误叫什么", detail 才是"这一次具体错在哪",
     * 返回给前端时优先展示 detail。
     *
     * @param code   错误码
     * @param detail 具体原因
     */
    public ServiceException(int code, String detail) {
        super("业务异常:" + code + ", 原因:" + detail);
        this.detail = detail;
        SysServiceException template = ERROR_MAP.get(code);
        if (template == null) {
            SysServiceException undefined = new SysServiceException();
            undefined.setCode(code);
            undefined.setTitle("未定义错误码:" + code);
            undefined.setReason(detail);
            this.exception = undefined;
            return;
        }
        // 复制一份, 避免把某次请求的具体原因写回全局字典
        SysServiceException copy = new SysServiceException();
        copy.setPk(template.getPk());
        copy.setCode(template.getCode());
        copy.setTitle(template.getTitle());
        copy.setMessage(template.getMessage());
        copy.setReason(detail);
        copy.setSuggest(template.getSuggest());
        this.exception = copy;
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
