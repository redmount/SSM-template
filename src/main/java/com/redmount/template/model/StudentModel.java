package com.redmount.template.model;

import com.redmount.template.base.model.TestClazz;
import com.redmount.template.base.model.TestExamRecord;
import com.redmount.template.base.model.TestStudent;
import com.redmount.template.base.repo.TestClazzMapper;
import com.redmount.template.base.repo.TestExamRecordMapper;
import com.redmount.template.base.repo.TestStudentMapper;
import com.redmount.template.core.annotation.RelationData;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;

@Data
@RelationData(baseDOClass = TestStudent.class, baseDOMapperClass = TestStudentMapper.class)
@Schema(description = "学生实体")
public class StudentModel extends TestStudent {
    @RelationData(baseDOClass = TestClazz.class, baseDOMapperClass = TestClazzMapper.class, foreignProperty = "clazzPk")
    ClazzModel clazz;

    /**
     * 一对多: 该学生的历次考试成绩, 记录表里存 student_pk
     */
    @RelationData(baseDOClass = TestExamRecord.class,
            baseDOMapperClass = TestExamRecordMapper.class,
            mainProperty = "studentPk",
            isOneToMany = true)
    @Schema(description = "历次考试成绩")
    List<ExamRecordModel> examRecords;
}
