package com.redmount.template.core.exception;

import com.redmount.template.system.model.SysServiceException;

/**
 * 技术故障异常.
 * <p>
 * 与 {@link ServiceException}(业务异常, HTTP 412) 平级: 业务异常是"调用方传的东西不对",
 * 技术故障是"服务自己出了问题"(数据库挂了、字段超长、连接超时等)。
 * 这两类必须分开, 前端对它们的处理方式完全不同: 业务异常要提示用户改输入, 技术故障要报警、重试或找运维。
 * <p>
 * HTTP 状态固定 500, 业务码使用 5xxxxx 段, 与业务异常的 1xxxxx 段互不重叠。
 *
 * @author 朱峰
 * @date 2026年12月4日
 */
public class TechnicalException extends RuntimeException {

    /**
     * 数据库操作失败(约束冲突、字段超长、类型不匹配、连接失败等)
     */
    public static final int DATABASE_FAILURE = 500001;

    /**
     * 未预期的内部错误
     */
    public static final int INTERNAL_FAILURE = 500000;

    private final int code;

    private final transient SysServiceException exception;

    public TechnicalException(int code, String title, String detail, Throwable cause) {
        super(title + (detail == null ? "" : ": " + detail), cause);
        this.code = code;
        SysServiceException serviceException = ServiceException.ERROR_MAP.get(code);
        if (serviceException == null) {
            serviceException = new SysServiceException();
            serviceException.setCode(code);
            serviceException.setTitle(title);
            serviceException.setMessage(detail);
            serviceException.setReason("服务内部出现技术故障, 不是请求参数的问题");
            serviceException.setSuggest("稍后重试; 若持续出现请把 traceId / 时间点提供给后端排查服务日志");
        }
        this.exception = serviceException;
    }

    /**
     * 把 Spring 的数据访问异常转成技术故障.
     * 原始异常保留在 cause 里, 只在日志中输出, 不回给前端。
     *
     * @param cause 数据访问异常
     * @return 技术故障异常
     */
    public static TechnicalException databaseFailure(Throwable cause) {
        return new TechnicalException(DATABASE_FAILURE, "数据库操作失败", cause.getMessage(), cause);
    }

    public int getCode() {
        return code;
    }

    public SysServiceException getException() {
        return exception;
    }
}