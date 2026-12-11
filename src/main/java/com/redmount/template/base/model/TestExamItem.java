package com.redmount.template.base.model;

import com.mybatisflex.annotation.Table;
import com.redmount.template.base.repo.TestExamItemMapper;
import com.redmount.template.core.BaseDO;
import com.redmount.template.core.annotation.RelationData;
import com.redmount.template.core.annotation.RelationalEntity;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;

import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 实体类请不要修改，如有改变请从数据库重新生成
 */
@Table("test_exam_item")
@Schema(description = "TestExamItem（考试单科成绩对象）")
@RelationalEntity
@Data
@EqualsAndHashCode(callSuper = true, onlyExplicitlyIncluded = true)
@RelationData(baseDOClass = TestExamItem.class, baseDOMapperClass = TestExamItemMapper.class)
public class TestExamItem extends BaseDO {
    @Schema(description = "成绩记录pk")
    private String recordPk;

    @Schema(description = "科目")
    private String subject;

    @Schema(description = "得分")
    private BigDecimal score;

    @Schema(description = "满分")
    private BigDecimal fullScore;
}
