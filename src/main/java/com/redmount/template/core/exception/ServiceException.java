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
 * <h2>兜底规则</h2>
 * 抛异常时按错误码去字典里查:
 * <ul>
 *   <li>查到 → 用字典那一行(标题/主体/建议), 只把本次的 {@code detail} 覆盖到 {@code reason};</li>
 *   <li>查不到 → 用统一的"未知异常", 但<b>错误码原样带给前端</b>,
 *       前端仍然能按码做分支, 不会因为字典少一行就只收到一个 500。</li>
 * </ul>
 * 之所以要兜底: 字典是运行时从库里读的, 库没同步、码写错、加载失败都会让查询落空,
 * 这种时候不该把异常吞掉, 也不该返回一个没有码的空壳。
 *
 * @author 朱峰
 * @date 2018年11月9日
 */
@Data
@Service
public class ServiceException extends RuntimeException {

    /**
     * 字典里查不到错误码时, 统一使用的标题
     */
    public static final String UNKNOWN_TITLE = "未知异常";

    /**
     * 不属于任何业务分类的异常使用的保留码
     * <p>
     * 用于"根本没想过会被抛出来"的异常(空指针、连接超时、第三方报错),
     * 让前端至少能拿到一个稳定的码, 而不是 {@code exception: null}。
     */
    public static final int UNKNOWN_CODE = 500000;

    Logger logger = LoggerFactory.getLogger(ServiceException.class);

    private SysServiceException exception;

    /**
     * 本次异常的细节说明, 用于覆盖字典里的通用文案
     */
    private String detail;

    public ServiceException() {
    }

    public ServiceException(int code) {
        this(code, null);
    }

    /**
     * 按错误码抛出异常, 并补充具体原因
     * <p>
     * 字典里的 title 是"这类错误叫什么", detail 才是"这一次具体错在哪",
     * 返回给前端时优先展示 detail。
     *
     * @param code   错误码
     * @param detail 具体原因, 可为 null
     */
    public ServiceException(int code, String detail) {
        super(detail == null ? "业务异常:" + code : "业务异常:" + code + ", 原因:" + detail);
        this.detail = detail;
        this.exception = describe(code, detail);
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

    /**
     * 按错误码取一个可以直接返回给前端的异常实体
     * <p>
     * 命中字典时复制一份模板, 不把本次请求的具体原因写回全局字典(那份是单例, 会被并发改写);
     * 未命中时造一个"未知异常", 但 code 保留原值 —— 前端拿到的码必须和抛出来的码一致,
     * 否则按码做分支的逻辑会失效。
     *
     * @param code   错误码
     * @param detail 具体原因, 可为 null
     * @return 异常实体, 永不为 null
     */
    public static SysServiceException describe(int code, String detail) {
        SysServiceException result = new SysServiceException();
        result.setCode(code);
        SysServiceException template = ERROR_MAP.get(code);
        if (template == null) {
            // 兜底: 字典里没有这一行, 可能是码写错、库没同步, 也可能是加载字典时就失败了
            result.setTitle(UNKNOWN_TITLE);
            result.setMessage("错误码 " + code + " 未在字典表中定义");
            result.setReason(detail);
            result.setSuggest("错误码由 sys_service_exception 统一维护, 需要的文案请补到该表");
            return result;
        }
        result.setPk(template.getPk());
        result.setTitle(template.getTitle());
        result.setMessage(template.getMessage());
        // 有具体原因就用具体原因, 没有就退回字典里的通用原因
        result.setReason(detail != null ? detail : template.getReason());
        result.setSuggest(template.getSuggest());
        return result;
    }

    public final static Map<Integer, SysServiceException> ERROR_MAP = new HashMap<Integer, SysServiceException>();

}