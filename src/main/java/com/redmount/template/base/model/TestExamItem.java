package com.redmount.template.base.model;

import com.redmount.template.base.repo.TestExamItemMapper;
import com.redmount.template.core.BaseDO;
import com.redmount.template.core.annotation.RelationData;
import com.redmount.template.core.annotation.Validate;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.persistence.*;
import java.io.Serializable;
import java.math.BigDecimal;
import lombok.Data;

/**
 * 表名：test_exam_item
 * 表注释：考试单科成绩表
*/
/**
 * @author Mybatis Generator
 */
@Table(name = "test_exam_item")
@Schema(description = "TestExamItem（考试单科成绩对象）")
@Data
@RelationData(baseDOClass = TestExamItem.class, baseDOMapperClass = TestExamItemMapper.class)
public class TestExamItem extends BaseDO implements Serializable {
    /**
     * 成绩记录pk
     */
    @Column(name = "record_pk")
    @Schema(description = "成绩记录pk")
    private String recordPk;

    /**
     * 科目
     */
    @Schema(description = "科目")
    private String subject;

    /**
     * 得分
     */
    @Schema(description = "得分")
    private BigDecimal score;

    /**
     * 满分
     */
    @Column(name = "full_score")
    @Schema(description = "满分")
    private BigDecimal fullScore;

    private static final long serialVersionUID = 1L;
}