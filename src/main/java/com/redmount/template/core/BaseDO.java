package com.redmount.template.core;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.mybatisflex.annotation.Id;
import com.mybatisflex.annotation.KeyType;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.io.Serializable;
import java.util.Date;

/**
 * 所有实体的基类
 * <ul>
 *     <li>pk 由业务侧生成(UUID)，因此 keyType 固定为 None，交由 MyBatis-Flex 原样写入</li>
 *     <li>created / updated 只用于持久化，不参与 JSON 输出(替代原先 FastJson 的全局字段过滤器)</li>
 * </ul>
 *
 * @author 朱峰
 * @date 2018年11月19日
 */
@Data
public class BaseDO implements Serializable {
    private static final long serialVersionUID = 1L;

    @Id(keyType = KeyType.None)
    @Schema(description = "主键")
    private String pk;

    @Schema(description = "数据创建时间")
    @JsonIgnore
    private Date created;

    @Schema(description = "数据最后一次更新时间")
    @JsonIgnore
    private Date updated;
}