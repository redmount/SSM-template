package com.redmount.template.base.model;

import com.fasterxml.jackson.annotation.JsonProperty;

import com.redmount.template.base.repo.TestClazzInfoMapper;
import com.redmount.template.core.BaseDOLogicDeletion;
import com.redmount.template.core.annotation.RelationData;
import com.redmount.template.core.annotation.Validate;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema;
import java.io.Serializable;
import com.mybatisflex.annotation.*;
import com.redmount.template.core.annotation.RelationedEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * @author Mybatis Generator
 */
@Table("test_clazz_info")
@Schema(description = "TestClazzInfo（班级信息扩展对象）")
@RelationedEntity
@Data
@EqualsAndHashCode(callSuper = true, onlyExplicitlyIncluded = true)
@RelationData(baseDOClass = TestClazzInfo.class, baseDOMapperClass = TestClazzInfoMapper.class)
public class TestClazzInfo extends BaseDOLogicDeletion implements Serializable {
    @Column("clazz_pk")
    @Schema(description = "")
    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
    private String clazzPk;

    @Schema(description = "")
    private String introduction;

    @Schema(description = "")
    private String info;

    private static final long serialVersionUID = 1L;
}
