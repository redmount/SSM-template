package com.redmount.template.core;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.redmount.template.system.model.SysServiceException;
import com.redmount.template.util.JsonUtil;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.experimental.Accessors;

/**
 * 统一API响应结果封装
 * <p>
 * getter/setter 全部交给 Lombok 生成。注意必须配 {@code @Accessors(chain = true)}：
 * {@code @Data} 默认生成的 setter 返回 void，而 {@link ResultGenerator} 和全局异常处理里
 * 都是 {@code .setCode(...).setMessage(...).setData(...)} 的链式写法，不链式就编译不过。
 *
 * @author 朱峰
 * @date 2018年11月12日
 */
@Data
@Accessors(chain = true)
public class Result<T> {
    @Schema(description = "结果码")
    private int code;
    @Schema(description = "结果简要信息")
    private String message;
    @Schema(description = "真正的返回结果")
    private T data;
    /**
     * 只有 count 类查询(按条件取数量)才会填这个字段, 其它接口不输出它。
     * <p>
     * 单独给一个字段而不是复用 data, 是因为 data 的类型随接口变化(列表/单条/数量),
     * 前端从 data 里取数量拿到的可能是种类完全不同的东西。
     */
    @Schema(description = "count 查询得到的数量")
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private Integer count;
    @Schema(description = "异常对象")
    private SysServiceException exception;

    public static String fillResultString(Integer code, String message, Object data) {
        Result result = new Result();
        result.code = code;
        result.message = message;
        result.data = data;
        return result.toString();
    }

    /**
     * 用结果码枚举设置 code
     * <p>
     * 必须手写：Lombok 生成 setter 时只按「方法名 + 参数个数」判重，
     * 类里已有 {@code setCode(ResultCode)} 这一个参数的重载，它就会跳过 {@code setCode(int)}。
     * 所以两个重载都自己写，别指望 {@code @Data} 补上 int 版本。
     *
     * @param resultCode 结果码枚举
     * @return this
     */
    public Result<T> setCode(ResultCode resultCode) {
        this.code = resultCode.code();
        return this;
    }

    /**
     * 按原始数字设置 code
     *
     * @param code 结果码
     * @return this
     */
    public Result<T> setCode(int code) {
        this.code = code;
        return this;
    }

    /**
     * 日志/调试用：直接输出 JSON，而不是 Lombok 默认的 {@code Result(code=..., data=...)} 形式
     */
    @Override
    public String toString() {
        return JsonUtil.toJson(this);
    }
}