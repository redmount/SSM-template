package com.redmount.template.base.model;

import com.fasterxml.jackson.annotation.JsonProperty;

import com.redmount.template.base.repo.TestStudentMapper;
import com.redmount.template.core.BaseDO;
import com.redmount.template.core.annotation.RelationData;
import com.redmount.template.core.annotation.Validate;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema;
import java.io.Serializable;
import com.mybatisflex.annotation.*;
import lombok.Data;

/**
 * @author Mybatis Generator
 */
@Table("test_student")
@Schema(description = "TestStudent（学生对象）")
@Data
@RelationData(baseDOClass = TestStudent.class, baseDOMapperClass = TestStudentMapper.class)
public class TestStudent extends BaseDO implements Serializable {
    /**
     * 学生名称
     */
    @Schema(description = "学生名称")
    private String name;

    /**
     * 所属班级pk
     */
    @Column("clazz_pk")
    @Schema(description = "所属班级pk")
    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
    private String clazzPk;

    private static final long serialVersionUID = 1L;
}