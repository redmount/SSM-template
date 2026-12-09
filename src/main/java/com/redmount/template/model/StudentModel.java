package com.redmount.template.model;

import com.redmount.template.base.model.TestClazz;
import com.redmount.template.base.model.TestExamRecord;
import com.redmount.template.base.model.TestStudent;
import com.redmount.template.base.repo.TestClazzMapper;
import com.redmount.template.base.repo.TestExamRecordMapper;
import com.redmount.template.base.repo.TestStudentMapper;
import com.redmount.template.core.annotation.Keywords;
import com.redmount.template.core.annotation.RelationData;
import io.swagger.v3.oas.annotations.media.Schema;
import com.redmount.template.core.annotation.RelationedEntity;
import com.redmount.template.service.ClazzService;
import com.redmount.template.service.ExamRecordService;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.util.List;

@RelationedEntity
@Data
@EqualsAndHashCode(callSuper = true, onlyExplicitlyIncluded = true)
@RelationData(baseDOClass = TestStudent.class, baseDOMapperClass = TestStudentMapper.class)
@Schema(description = "学生实体")
public class StudentModel extends TestStudent {
    // 重声明父类字段, 仅为挂上 @Keywords 让 /student?keywords= 生效(生成器产出的 DO 不带头注解, 重新生成会被覆盖)
    @Keywords
    @Schema(description = "学生名称")
    private String name;

    @RelationData(baseDOClass = TestClazz.class, baseDOMapperClass = TestClazzMapper.class, baseServiceClass = ClazzService.class, foreignProperty = "clazzPk")
    ClazzModel clazz;

    // 一对多关系: 学生知道自己考过哪些试, 每条成绩记录里记录了学生的主键
    @RelationData(baseDOClass = TestExamRecord.class, baseDOMapperClass = TestExamRecordMapper.class,
            baseServiceClass = ExamRecordService.class,
            mainProperty = "studentPk", isOneToMany = true)
    @Schema(description = "考试成绩记录列表")
    private List<ExamRecordModel> examRecords;
}
