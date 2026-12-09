package com.redmount.template.system.model;

import com.redmount.template.core.BaseDOLogicDeletion;
import com.redmount.template.core.annotation.RelationData;
import com.redmount.template.system.repo.SysServiceExceptionMapper;
import com.redmount.template.core.annotation.RelationedEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import com.mybatisflex.annotation.Table;

/**
 * @author 朱峰
 * @date 2018年11月19日
 */
@RelationedEntity
@Data
@EqualsAndHashCode(callSuper = true, onlyExplicitlyIncluded = true)
@Table("sys_service_exception")
@RelationData(baseDOClass = SysServiceException.class, baseDOMapperClass = SysServiceExceptionMapper.class)
public class SysServiceException extends BaseDOLogicDeletion {

    private Integer code;

    /**
     * 异常标题
     */
    private String title;

    /**
     * 异常信息主体
     */
    private String message;

    /**
     * 造成异常的原因
     */
    private String reason;

    /**
     * 建议操作
     */
    private String suggest;
}
