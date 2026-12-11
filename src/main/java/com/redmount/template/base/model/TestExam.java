package com.redmount.template.base.model;

import com.mybatisflex.annotation.Table;
import com.redmount.template.base.repo.TestExamMapper;
import com.redmount.template.core.BaseDO;
import com.redmount.template.core.annotation.RelationData;
import com.redmount.template.core.annotation.RelationalEntity;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDateTime;

import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 实体类请不要修改，如有改变请从数据库重新生成
 */
@Table("test_exam")
@Schema(description = "TestExam（考试对象）")
@RelationalEntity
@Data
@EqualsAndHashCode(callSuper = true, onlyExplicitlyIncluded = true)
@RelationData(baseDOClass = TestExam.class, baseDOMapperClass = TestExamMapper.class)
public class TestExam extends BaseDO {
    @Schema(description = "考试名称")
    private String name;

    @Schema(description = "所属班级pk")
    private String clazzPk;

    @Schema(description = "考试时间")
    private LocalDateTime examDate;

    @Schema(description = "备注")
    private String remark;
}
