package com.redmount.template.base.model;

import com.redmount.template.base.repo.TestTeacherMapper;
import com.redmount.template.core.BaseDO;
import com.redmount.template.core.annotation.RelationData;
import io.swagger.v3.oas.annotations.media.Schema;

import com.mybatisflex.annotation.*;
import com.redmount.template.core.annotation.RelationalEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * @author Mybatis Generator
 */
@Table("test_teacher")
@Schema(description = "TestTeacher（教师对象）")
@RelationalEntity
@Data
@EqualsAndHashCode(callSuper = true, onlyExplicitlyIncluded = true)
@RelationData(baseDOClass = TestTeacher.class, baseDOMapperClass = TestTeacherMapper.class)
public class TestTeacher extends BaseDO {
    /**
     * 教师名称
     */
    @Schema(description = "教师名称")
    private String name;
}
