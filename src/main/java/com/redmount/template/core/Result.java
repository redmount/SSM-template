package com.redmount.template.core;

import com.redmount.template.system.model.SysServiceException;
import com.redmount.template.util.JsonUtil;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 统一API响应结果封装
 *
 * @author 朱峰
 * @date 2018年11月12日
 */
public class Result<T> {
    @Schema(description = "结果码")
    private int code;
    @Schema(description = "结果简要信息")
    private String message;
    @Schema(description = "真正的返回结果")
    private T data;
    @Schema(description = "异常对象")
    private SysServiceException exception;

    public static String fillResultString(Integer code, String message, Object data) {
        Result result = new Result();
        result.code = code;
        result.message = message;
        result.data = data;
        return result.toString();
    }

    public Result setException(SysServiceException exception) {
        this.exception = exception;
        return this;
    }

    public SysServiceException getException() {
        return this.exception;
    }

    public void setCode(int code) {
        this.code = code;
    }

    public int getCode() {
        return code;
    }

    public Result setCode(ResultCode resultCode) {
        this.code = resultCode.code();
        return this;
    }

    public String getMessage() {
        return message;
    }

    public Result setMessage(String message) {
        this.message = message;
        return this;
    }

    public T getData() {
        return data;
    }

    public Result setData(T data) {
        this.data = data;
        return this;
    }

    @Override
    public String toString() {
        return JsonUtil.toJson(this);
    }
}
