package com.redmount.template.core;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.mybatisflex.annotation.Column;
import com.redmount.template.core.annotation.RelationedEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 带逻辑删除的实体基类
 * <p>
 * 所有业务 DO 都继承本类, 表上对应 {@code deleted} 列。
 * {@code isLogicDelete = true} 让 MyBatis-Flex 自动接管:
 * <ul>
 *     <li>{@code select*} 自动追加 {@code deleted = 0}</li>
 *     <li>{@code deleteById} / {@code deleteByQuery} 自动改写为 {@code update ... set deleted = 1}</li>
 *     <li>{@code update*} 自动追加 {@code deleted = 0}, 防止更新到已删除的行</li>
 * </ul>
 * 手写的注解 SQL(如 {@code Mapper.updateColumns} / {@code clearReference}) 不受框架接管,
 * 必须自己带上 {@code deleted = 0}。
 *
 * @author 朱峰
 */
@RelationedEntity
@Data
@EqualsAndHashCode(callSuper = true, onlyExplicitlyIncluded = true)
public class BaseDOLogicDeletion extends BaseDO {
    /**
     * 逻辑删除标记: 0 未删除, 1 已删除
     */
    @Column(isLogicDelete = true)
    @JsonIgnore
    private Boolean deleted = false;
}