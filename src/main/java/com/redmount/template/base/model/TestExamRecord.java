package com.redmount.template.base.model;

import com.mybatisflex.annotation.Table;
import com.redmount.template.base.repo.TestExamRecordMapper;
import com.redmount.template.core.BaseDOLogicDeletion;
import com.redmount.template.core.annotation.RelationData;
import io.swagger.v3.oas.annotations.media.Schema;
import java.io.Serializable;
import java.math.BigDecimal;
import com.redmount.template.core.annotation.RelationedEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 实体类请不要修改，如有改变请从数据库重新生成
 */
@Table("test_exam_record")
@Schema(description = "TestExamRecord（考试成绩记录对象）")
@RelationedEntity
@Data
@EqualsAndHashCode(callSuper = true, onlyExplicitlyIncluded = true)
@RelationData(baseDOClass = TestExamRecord.class, baseDOMapperClass = TestExamRecordMapper.class)
public class TestExamRecord extends BaseDOLogicDeletion implements Serializable {
    @Schema(description = "考试pk")
    private String examPk;

    @Schema(description = "学生pk")
    private String studentPk;

    @Schema(description = "总分")
    private BigDecimal totalScore;

    @Schema(description = "班级名次")
    private Integer classRank;

    @Schema(description = "评语")
    private String remark;

    private static final long serialVersionUID = 1L;
}
