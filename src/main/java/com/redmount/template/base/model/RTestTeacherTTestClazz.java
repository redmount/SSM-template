package com.redmount.template.base.model;

import com.fasterxml.jackson.annotation.JsonProperty;

import com.redmount.template.base.repo.RTestTeacherTTestClazzMapper;
import com.redmount.template.core.BaseDO;
import com.redmount.template.core.annotation.RelationData;
import com.redmount.template.core.annotation.RelationalEntity;
import io.swagger.v3.oas.annotations.media.Schema;

import com.mybatisflex.annotation.*;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * @author Mybatis Generator
 */
@Table("r_test_teacher_t_test_clazz")
@Schema(description = "RTestTeacherTTestClazz（）")
@RelationalEntity
@Data
@EqualsAndHashCode(callSuper = true, onlyExplicitlyIncluded = true)
@RelationData(baseDOClass = RTestTeacherTTestClazz.class, baseDOMapperClass = RTestTeacherTTestClazzMapper.class)
public class RTestTeacherTTestClazz extends BaseDO {
    @Column("teacher_pk")
    @Schema(description = "")
    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
    private String teacherPk;

    @Column("clazz_pk")
    @Schema(description = "")
    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
    private String clazzPk;

    /**
     * 中间表 r_test_teacher_t_test_clazz 上的 name 列：这里存任教学科（如「语文」）
     */
    @Column("name")
    @Schema(description = "任教学科")
    private String name;

    /**
     * 中间表上的 count 列：这里存该科目的周课时数
     */
    @Column("count")
    @Schema(description = "周课时")
    private Integer count;
}
