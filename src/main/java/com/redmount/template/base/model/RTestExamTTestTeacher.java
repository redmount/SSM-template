package com.redmount.template.base.model;

import com.mybatisflex.annotation.Table;
import com.redmount.template.base.repo.RTestExamTTestTeacherMapper;
import com.redmount.template.core.BaseDOLogicDeletion;
import com.redmount.template.core.annotation.RelationData;
import io.swagger.v3.oas.annotations.media.Schema;
import java.io.Serializable;
import com.redmount.template.core.annotation.RelationedEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 实体类请不要修改，如有改变请从数据库重新生成
 */
@Table("r_test_exam_t_test_teacher")
@Schema(description = "RTestExamTTestTeacher（考试与教师关系对象）")
@RelationedEntity
@Data
@EqualsAndHashCode(callSuper = true, onlyExplicitlyIncluded = true)
@RelationData(baseDOClass = RTestExamTTestTeacher.class, baseDOMapperClass = RTestExamTTestTeacherMapper.class)
public class RTestExamTTestTeacher extends BaseDOLogicDeletion implements Serializable {
    @Schema(description = "考试pk")
    private String examPk;

    @Schema(description = "教师pk")
    private String teacherPk;

    @Schema(description = "参与角色(命题/监考/阅卷)")
    private String role;

    private static final long serialVersionUID = 1L;
}
