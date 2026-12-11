package com.redmount.template.base.model;

import com.fasterxml.jackson.annotation.JsonProperty;

import com.redmount.template.base.repo.TestClazzInfoMapper;
import com.redmount.template.core.BaseDO;
import com.redmount.template.core.annotation.RelationData;
import io.swagger.v3.oas.annotations.media.Schema;

import com.mybatisflex.annotation.*;
import com.redmount.template.core.annotation.RelationalEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * @author Mybatis Generator
 */
@Table("test_clazz_info")
@Schema(description = "TestClazzInfo（班级信息扩展对象）")
@RelationalEntity
@Data
@EqualsAndHashCode(callSuper = true, onlyExplicitlyIncluded = true)
@RelationData(baseDOClass = TestClazzInfo.class, baseDOMapperClass = TestClazzInfoMapper.class)
public class TestClazzInfo extends BaseDO {
    @Column("clazz_pk")
    @Schema(description = "")
    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
    private String clazzPk;

    @Schema(description = "")
    private String introduction;

    @Schema(description = "")
    private String info;
}
