package com.redmount.template.model;

import com.redmount.template.base.model.TestExam;
import com.redmount.template.base.model.TestExamItem;
import com.redmount.template.base.model.TestExamRecord;
import com.redmount.template.base.model.TestStudent;
import com.redmount.template.base.repo.TestExamItemMapper;
import com.redmount.template.base.repo.TestExamMapper;
import com.redmount.template.base.repo.TestExamRecordMapper;
import com.redmount.template.base.repo.TestStudentMapper;
import com.redmount.template.base.service.TestExamItemBaseService;
import com.redmount.template.core.annotation.RelationData;
import io.swagger.v3.oas.annotations.media.Schema;
import com.redmount.template.core.annotation.RelationedEntity;
import com.redmount.template.service.ExamService;
import com.redmount.template.service.StudentService;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.util.List;

/**
 * 考试成绩记录实体(一场考试 + 一个学生 对应一条记录).
 * <p>
 * 关系说明:
 * <ul>
 *     <li>exam: 一对一, 考试的主键记录在成绩表(exam_pk)里</li>
 *     <li>student: 一对一, 学生的主键记录在成绩表(student_pk)里</li>
 *     <li>items: 一对多, 每条单科成绩记录了自己属于哪条成绩记录(record_pk)</li>
 * </ul>
 *
 * @author 朱峰
 */
@RelationedEntity
@Data
@EqualsAndHashCode(callSuper = true, onlyExplicitlyIncluded = true)
@RelationData(baseDOClass = TestExamRecord.class, baseDOMapperClass = TestExamRecordMapper.class)
@Schema(description = "考试成绩记录实体")
public class ExamRecordModel extends TestExamRecord {

    @RelationData(baseDOClass = TestExam.class, baseDOMapperClass = TestExamMapper.class,
            baseServiceClass = ExamService.class,
            foreignProperty = "examPk")
    @Schema(description = "所属考试")
    private ExamModel exam;

    @RelationData(baseDOClass = TestStudent.class, baseDOMapperClass = TestStudentMapper.class,
            baseServiceClass = StudentService.class,
            foreignProperty = "studentPk")
    @Schema(description = "学生")
    private StudentModel student;

    @RelationData(baseDOClass = TestExamItem.class, baseDOMapperClass = TestExamItemMapper.class,
            baseServiceClass = TestExamItemBaseService.class,
            mainProperty = "recordPk", isOneToMany = true)
    @Schema(description = "各科成绩列表")
    private List<TestExamItem> items;
}
