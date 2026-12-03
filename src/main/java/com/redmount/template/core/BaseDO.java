package com.redmount.template.core;

import com.alibaba.fastjson2.annotation.JSONField;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import jakarta.persistence.Id;
import java.io.Serializable;
import java.util.Date;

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
    @JSONField(serialize = false)
    private Date created;

    @Schema(description = "数据最后一次更新时间")
    @JSONField(serialize = false)
    private Date updated;
}
