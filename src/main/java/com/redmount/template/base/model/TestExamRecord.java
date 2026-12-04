package com.redmount.template.base.model;

import com.redmount.template.base.repo.TestExamRecordMapper;
import com.redmount.template.core.BaseDO;
import com.redmount.template.core.annotation.RelationData;
import com.redmount.template.core.annotation.Validate;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.persistence.*;
import java.io.Serializable;
import java.math.BigDecimal;
import lombok.Data;

/**
 * 表名：test_exam_record
 * 表注释：考试成绩记录表
*/
/**
 * @author Mybatis Generator
 */
@Table(name = "test_exam_record")
@Schema(description = "TestExamRecord（考试成绩记录对象）")
@Data
@RelationData(baseDOClass = TestExamRecord.class, baseDOMapperClass = TestExamRecordMapper.class)
public class TestExamRecord extends BaseDO implements Serializable {
    /**
     * 考试pk
     */
    @Column(name = "exam_pk")
    @Schema(description = "考试pk")
    private String examPk;

    /**
     * 学生pk
     */
    @Column(name = "student_pk")
    @Schema(description = "学生pk")
    private String studentPk;

    /**
     * 总分
     */
    @Column(name = "total_score")
    @Schema(description = "总分")
    private BigDecimal totalScore;

    /**
     * 班级名次
     */
    @Column(name = "class_rank")
    @Schema(description = "班级名次")
    private Integer classRank;

    /**
     * 评语
     */
    @Schema(description = "评语")
    private String remark;

    private static final long serialVersionUID = 1L;
}