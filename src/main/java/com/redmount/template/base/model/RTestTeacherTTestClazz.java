package com.redmount.template.base.model;

import com.fasterxml.jackson.annotation.JsonProperty;

import com.redmount.template.base.repo.RTestTeacherTTestClazzMapper;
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
@Table("r_test_teacher_t_test_clazz")
@Schema(description = "RTestTeacherTTestClazz（）")
@Data
@RelationData(baseDOClass = RTestTeacherTTestClazz.class, baseDOMapperClass = RTestTeacherTTestClazzMapper.class)
public class RTestTeacherTTestClazz extends BaseDO implements Serializable {
    @Column("teacher_pk")
    @Schema(description = "")
    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
    private String teacherPk;

    @Column("clazz_pk")
    @Schema(description = "")
    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
    private String clazzPk;

    /**
     * 中间表上没有这两列，属于业务侧的临时字段，标记忽略，避免出现在 SQL 的列清单里
     * （tk.mybatis 时代没有 @Transient，这里补上 MyBatis-Flex 的等价写法）
     */
    @Column(ignore = true)
    @Schema(description = "")
    private String course;

    @Column(ignore = true)
    @Schema(description = "")
    private Integer count;

    private static final long serialVersionUID = 1L;
}