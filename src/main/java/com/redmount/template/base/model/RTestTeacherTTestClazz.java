package com.redmount.template.base.model;

import com.redmount.template.base.repo.RTestTeacherTTestClazzMapper;
import com.redmount.template.core.BaseDO;
import com.redmount.template.core.annotation.RelationData;
import com.redmount.template.core.annotation.Validate;
import io.swagger.v3.oas.annotations.media.Schema;
import java.io.Serializable;
import jakarta.persistence.*;
import lombok.Data;

/**
 * @author Mybatis Generator
 */
@Table(name = "r_test_teacher_t_test_clazz")
@Schema(description = "RTestTeacherTTestClazz（）")
@Data
@RelationData(baseDOClass = RTestTeacherTTestClazz.class, baseDOMapperClass = RTestTeacherTTestClazzMapper.class)
public class RTestTeacherTTestClazz extends BaseDO implements Serializable {
    @Column(name = "teacher_pk")
    @Schema(description = "")
    private String teacherPk;

    @Column(name = "clazz_pk")
    @Schema(description = "")
    private String clazzPk;

    @Schema(description = "")
    private String course;

    @Schema(description = "")
    private Integer count;

    private static final long serialVersionUID = 1L;
}