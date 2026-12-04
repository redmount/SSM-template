package com.redmount.template.model;

import com.redmount.template.base.model.TestExamItem;
import com.redmount.template.base.model.TestExamRecord;
import com.redmount.template.base.model.TestStudent;
import com.redmount.template.base.repo.TestExamItemMapper;
import com.redmount.template.base.repo.TestExamRecordMapper;
import com.redmount.template.base.repo.TestStudentMapper;
import com.redmount.template.core.annotation.RelationData;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.util.List;

/**
 * 考试成绩记录实体.
 * <p>
 * 挂在考试下面, 自己再带出单科成绩(第 4 层).
 * student 刻意使用裸 DO: StudentModel 里还挂着 clazz, 用 Model 会形成
 * Clazz -> Exam -> Record -> Student -> Clazz 的闭环, 这里只需要学生的基础信息.
 *
 * @author 朱峰
 * @date 2026年12月4日
 */
@EqualsAndHashCode(callSuper = true)
@Data
@RelationData(baseDOClass = TestExamRecord.class, baseDOMapperClass = TestExamRecordMapper.class)
@Schema(description = "考试成绩记录实体")
public class ExamRecordModel extends TestExamRecord {

    /**
     * 一对多: 单科成绩, 第 4 层, 到这一层不再往下展开
     */
    @RelationData(baseDOClass = TestExamItem.class,
            baseDOMapperClass = TestExamItemMapper.class,
            mainProperty = "recordPk",
            isOneToMany = true)
    @Schema(description = "单科成绩列表")
    private List<TestExamItem> items;

    /**
     * 一对一: 这条成绩属于哪个学生, 记录表里存 student_pk
     * <p>
     * 用 StudentModel 而不是裸 TestStudent, 这样 relations 写
     * examRecords.student.clazz、examRecords.student.examRecords 都能继续展开;
     * 允许与 ClazzModel.students 互为环, 展开深度由 relations 控制。
     */
    @RelationData(baseDOClass = TestStudent.class,
            baseDOMapperClass = TestStudentMapper.class,
            foreignProperty = "studentPk")
    @Schema(description = "对应学生")
    private StudentModel student;
}