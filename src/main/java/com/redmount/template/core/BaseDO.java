package com.redmount.template.core;

import com.alibaba.fastjson2.annotation.JSONField;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import jakarta.persistence.Column;
import jakarta.persistence.Id;
import java.io.Serializable;
import java.util.Date;
import java.util.Set;

/**
 * @author 朱峰
 * @date 2018年11月19日
 */
@Data
public class BaseDO implements Serializable {
    private static final long serialVersionUID = 1L;
    @Id
    @Schema(description = "主键")
    private String pk;

    @Schema(description = "数据创建时间")
    // updatable = false: tk.mybatis 生成 update 语句时不会带这一列, 保证创建时间写一次之后不再被改
    @Column(updatable = false)
    @JSONField(serialize = false)
    private Date created;

    @Schema(description = "数据最后一次更新时间")
    @JSONField(serialize = false)
    private Date updated;

    /**
     * 本次请求的 JSON 里真实出现过的字段名.
     * <p>
     * 只在反序列化时由框架填充, 不落库、不返回给前端。
     * 用途: 区分"字段没传"和"显式传了 null" —— PUT 里后者才表示强制写库。
     */
    @Schema(hidden = true)
    @JSONField(serialize = false, deserialize = false)
    private transient Set<String> presentFields;

    /**
     * 判断本次请求里是否真的带了这个字段
     *
     * @param fieldName 字段名
     * @return 带了(或无法判断时)返回 true
     */
    public boolean isFieldPresent(String fieldName) {
        if (presentFields == null || presentFields.isEmpty()) {
            // 不是从 JSON 请求进来的(比如程序内部直接调用), 沿用"传了就是有"的旧口径
            return true;
        }
        return presentFields.contains(fieldName);
    }
}
