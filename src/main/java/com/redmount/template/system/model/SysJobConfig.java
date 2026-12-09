package com.redmount.template.system.model;

import com.mybatisflex.annotation.Table;
import com.redmount.template.core.BaseDOLogicDeletion;
import com.redmount.template.core.annotation.RelationedEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.Accessors;

/**
 * 定时任务配置。
 * <p>
 * pk / created / updated 已由 {@link BaseDO} 提供，此处不再重复声明，
 * 否则 MyBatis-Flex 会把同一列映射两次。
 */
@Table("sys_job_config")
@RelationedEntity
@Data
@EqualsAndHashCode(callSuper = true, onlyExplicitlyIncluded = true)
@Accessors(chain = false)
public class SysJobConfig extends BaseDOLogicDeletion {
    private String name;
}
