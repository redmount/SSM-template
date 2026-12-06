package com.redmount.template.system.model;

import com.mybatisflex.annotation.Table;
import com.redmount.template.core.BaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.Accessors;

/**
 * 定时任务配置。
 * <p>
 * pk / created / updated 已由 {@link BaseDO} 提供，此处不再重复声明，
 * 否则 MyBatis-Flex 会把同一列映射两次。
 */
@EqualsAndHashCode(callSuper = true)
@Table("sys_job_config")
@Data
@Accessors(chain = false)
public class SysJobConfig extends BaseDO {
    private String name;
}