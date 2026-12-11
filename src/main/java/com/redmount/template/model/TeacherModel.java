package com.redmount.template.model;

import com.redmount.template.base.model.RTestExamTTestTeacher;
import com.redmount.template.base.model.RTestTeacherTTestClazz;
import com.redmount.template.base.model.TestClazz;
import com.redmount.template.base.model.TestExam;
import com.redmount.template.base.model.TestTeacher;
import com.redmount.template.base.repo.RTestExamTTestTeacherMapper;
import com.redmount.template.base.repo.RTestTeacherTTestClazzMapper;
import com.redmount.template.base.repo.TestClazzMapper;
import com.redmount.template.base.repo.TestExamMapper;
import com.redmount.template.base.repo.TestTeacherMapper;
import com.redmount.template.core.annotation.Keywords;
import com.redmount.template.core.annotation.RelationData;
import com.redmount.template.core.annotation.RelationalEntity;
import io.swagger.v3.oas.annotations.media.Schema;
import com.redmount.template.service.ClazzService;
import com.redmount.template.service.ExamService;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.util.List;

@RelationalEntity
@Data
@EqualsAndHashCode(callSuper = true, onlyExplicitlyIncluded = true)
@RelationData(baseDOClass = TestTeacher.class, baseDOMapperClass = TestTeacherMapper.class)
public class TeacherModel extends TestTeacher {
    // 重声明父类字段, 仅为挂上 @Keywords 让 /teacher?keywords= 生效
    @Keywords
    @Schema(description = "教师名称")
    private String name;
    @RelationData(baseDOClass = TestClazz.class,
            baseDOMapperClass = TestClazzMapper.class,
            baseServiceClass = ClazzService.class,
            isManyToMany = true,
            relationDOClass = RTestTeacherTTestClazz.class,
            relationDOMapperClass = RTestTeacherTTestClazzMapper.class,
            foreignProperty = "clazzPk",
            mainProperty = "teacherPk")
    private List<ClazzModel> clazzes;

    @RelationData(baseDOClass = RTestTeacherTTestClazz.class, isRelation = true)
    @Schema(description = "教师和班级的关系描述数据")
    private RTestTeacherTTestClazz courseData;

    // 多对多关系: 教师知道自己参加过哪些考试, 考试也知道有哪些教师参与, 中间表还记录了参与角色
    @RelationData(baseDOClass = TestExam.class,
            baseDOMapperClass = TestExamMapper.class,
            baseServiceClass = ExamService.class,
            isManyToMany = true,
            relationDOClass = RTestExamTTestTeacher.class,
            relationDOMapperClass = RTestExamTTestTeacherMapper.class,
            mainProperty = "teacherPk",
            foreignProperty = "examPk")
    @Schema(description = "参与的考试列表")
    private List<ExamModel> exams;

    @RelationData(baseDOClass = RTestExamTTestTeacher.class, isRelation = true)
    @Schema(description = "教师和考试的关系描述数据(含参与角色)")
    private RTestExamTTestTeacher examRelation;
}
