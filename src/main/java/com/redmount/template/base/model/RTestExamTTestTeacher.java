package com.redmount.template.base.model;

import com.redmount.template.base.repo.RTestExamTTestTeacherMapper;
import com.redmount.template.core.BaseDO;
import com.redmount.template.core.annotation.RelationData;
import com.redmount.template.core.annotation.Validate;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.persistence.*;
import java.io.Serializable;
import lombok.Data;

/**
 * 表名：r_test_exam_t_test_teacher
 * 表注释：考试与教师关系表
*/
/**
 * @author Mybatis Generator
 */
@Table(name = "r_test_exam_t_test_teacher")
@Schema(description = "RTestExamTTestTeacher（考试与教师关系对象）")
@Data
@RelationData(baseDOClass = RTestExamTTestTeacher.class, baseDOMapperClass = RTestExamTTestTeacherMapper.class)
public class RTestExamTTestTeacher extends BaseDO implements Serializable {
    /**
     * 考试pk
     */
    @Column(name = "exam_pk")
    @Schema(description = "考试pk")
    private String examPk;

    /**
     * 教师pk
     */
    @Column(name = "teacher_pk")
    @Schema(description = "教师pk")
    private String teacherPk;

    /**
     * 参与角色(命题/监考/阅卷)
     */
    @Schema(description = "参与角色(命题/监考/阅卷)")
    private String role;

    private static final long serialVersionUID = 1L;
}