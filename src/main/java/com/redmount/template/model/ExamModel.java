package com.redmount.template.model;

import com.redmount.template.base.model.RTestExamTTestTeacher;
import com.redmount.template.base.model.TestExam;
import com.redmount.template.base.model.TestExamRecord;
import com.redmount.template.base.model.TestTeacher;
import com.redmount.template.base.repo.RTestExamTTestTeacherMapper;
import com.redmount.template.base.repo.TestExamMapper;
import com.redmount.template.base.repo.TestExamRecordMapper;
import com.redmount.template.base.repo.TestTeacherMapper;
import com.redmount.template.core.annotation.RelationData;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.util.List;

/**
 * 考试实体.
 * <p>
 * 层级: 班级 -> 考试 -> 成绩记录 -> 单科成绩(4 层), 另有考试与教师的多对多关系.
 *
 * @author 朱峰
 * @date 2026年12月4日
 */
@EqualsAndHashCode(callSuper = true)
@Data
@RelationData(baseDOClass = TestExam.class, baseDOMapperClass = TestExamMapper.class)
@Schema(description = "考试实体")
public class ExamModel extends TestExam {

    /**
     * 一对多: 成绩记录, 记录表里存 exam_pk
     */
    @RelationData(baseDOClass = TestExamRecord.class,
            baseDOMapperClass = TestExamRecordMapper.class,
            mainProperty = "examPk",
            isOneToMany = true)
    @Schema(description = "成绩记录列表")
    private List<ExamRecordModel> records;

    /**
     * 多对多: 参与本次考试的教师, 中间表 r_test_exam_t_test_teacher
     */
    @RelationData(baseDOClass = TestTeacher.class,
            baseDOMapperClass = TestTeacherMapper.class,
            isManyToMany = true,
            relationDOClass = RTestExamTTestTeacher.class,
            relationDOMapperClass = RTestExamTTestTeacherMapper.class,
            foreignProperty = "teacherPk",
            mainProperty = "examPk")
    @Schema(description = "参与教师列表")
    private List<TeacherModel> teachers;

    /**
     * 关系描述数据: 仅当本考试是通过教师的多对多关系被带出时才有值
     */
    @RelationData(baseDOClass = RTestExamTTestTeacher.class,
            baseDOMapperClass = RTestExamTTestTeacherMapper.class,
            isRelation = true)
    @Schema(description = "考试与教师的关系数据")
    private RTestExamTTestTeacher teacherRelation;
}