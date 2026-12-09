package com.redmount.template.base.model;

import com.fasterxml.jackson.annotation.JsonProperty;

import com.redmount.template.base.repo.TestClazzMapper;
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
@Table("test_clazz")
@Schema(description = "TestClazz（班级对象）")
@RelationedEntity
@Data
@EqualsAndHashCode(callSuper = true, onlyExplicitlyIncluded = true)
@RelationData(baseDOClass = TestClazz.class, baseDOMapperClass = TestClazzMapper.class)
public class TestClazz extends BaseDOLogicDeletion implements Serializable {
    /**
     * 班级名称
     */
    @Schema(description = "班级名称")
    private String name;

    /**
     * 班主任pk
     */
    @Column("adviser_pk")
    @Schema(description = "班主任pk")
    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
    private String adviserPk;

    @Column("nick_name")
    @Schema(description = "")
    private String nickName;

    @Schema(description = "")
    private String detail;

    private static final long serialVersionUID = 1L;
}
