package com.redmount.template.base.model;

import com.redmount.template.base.repo.TestExamMapper;
import com.redmount.template.core.BaseDO;
import com.redmount.template.core.annotation.RelationData;
import com.redmount.template.core.annotation.Validate;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.persistence.*;
import java.io.Serializable;
import java.util.Date;
import lombok.Data;

/**
 * 表名：test_exam
 * 表注释：考试表
*/
/**
 * @author Mybatis Generator
 */
@Table(name = "test_exam")
@Schema(description = "TestExam（考试对象）")
@Data
@RelationData(baseDOClass = TestExam.class, baseDOMapperClass = TestExamMapper.class)
public class TestExam extends BaseDO implements Serializable {
    /**
     * 考试名称
     */
    @Schema(description = "考试名称")
    private String name;

    /**
     * 所属班级pk
     */
    @Column(name = "clazz_pk")
    @Schema(description = "所属班级pk")
    private String clazzPk;

    /**
     * 考试时间
     */
    @Column(name = "exam_date")
    @Schema(description = "考试时间")
    private Date examDate;

    /**
     * 备注
     */
    @Schema(description = "备注")
    private String remark;

    private static final long serialVersionUID = 1L;
}