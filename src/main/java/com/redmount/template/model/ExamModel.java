package com.redmount.template.model;

import com.redmount.template.base.model.RTestExamTTestTeacher;
import com.redmount.template.base.model.TestClazz;
import com.redmount.template.base.model.TestExam;
import com.redmount.template.base.model.TestExamRecord;
import com.redmount.template.base.model.TestTeacher;
import com.redmount.template.base.repo.RTestExamTTestTeacherMapper;
import com.redmount.template.base.repo.TestClazzMapper;
import com.redmount.template.base.repo.TestExamMapper;
import com.redmount.template.base.repo.TestExamRecordMapper;
import com.redmount.template.base.repo.TestTeacherMapper;
import com.redmount.template.core.annotation.Keywords;
import com.redmount.template.core.annotation.RelationData;
import com.redmount.template.core.annotation.RelationalEntity;
import io.swagger.v3.oas.annotations.media.Schema;
import com.redmount.template.service.ClazzService;
import com.redmount.template.service.ExamRecordService;
import com.redmount.template.service.TeacherService;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.util.List;

/**
 * 考试实体.
 * <p>
 * 关系说明:
 * <ul>
 *     <li>clazz: 一对一, 班级的主键记录在考试表(clazz_pk)里</li>
 *     <li>records: 一对多, 每条成绩记录记录了自己属于哪场考试(exam_pk)</li>
 *     <li>teachers: 多对多, 通过 r_test_exam_t_test_teacher 中间表, 中间表上的 role 是参与角色</li>
 * </ul>
 *
 * @author 朱峰
 */
@RelationalEntity
@Data
@EqualsAndHashCode(callSuper = true, onlyExplicitlyIncluded = true)
@RelationData(baseDOClass = TestExam.class, baseDOMapperClass = TestExamMapper.class)
@Schema(description = "考试实体")
public class ExamModel extends TestExam {

    @RelationData(baseDOClass = TestClazz.class, baseDOMapperClass = TestClazzMapper.class,
            baseServiceClass = ClazzService.class,
            foreignProperty = "clazzPk")
    @Schema(description = "所属班级")
    private ClazzModel clazz;

    @RelationData(baseDOClass = TestExamRecord.class, baseDOMapperClass = TestExamRecordMapper.class,
            baseServiceClass = ExamRecordService.class,
            mainProperty = "examPk", isOneToMany = true)
    @Schema(description = "成绩记录列表")
    private List<ExamRecordModel> records;

    @RelationData(baseDOClass = TestTeacher.class, baseDOMapperClass = TestTeacherMapper.class,
            baseServiceClass = TeacherService.class,
            isManyToMany = true,
            relationDOClass = RTestExamTTestTeacher.class,
            relationDOMapperClass = RTestExamTTestTeacherMapper.class,
            mainProperty = "examPk", foreignProperty = "teacherPk")
    @Schema(description = "参与教师列表")
    private List<TeacherModel> teachers;

    @RelationData(baseDOClass = RTestExamTTestTeacher.class,
            baseDOMapperClass = RTestExamTTestTeacherMapper.class, isRelation = true)
    @Schema(description = "考试与教师的关系描述数据(含参与角色)")
    private RTestExamTTestTeacher teacherRelation;

    @Keywords
    @Schema(description = "考试名称")
    private String name;

    @Keywords
    @Schema(description = "备注")
    private String remark;
}
