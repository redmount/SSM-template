package com.redmount.template.base.model;

import com.redmount.template.base.repo.TestTeacherMapper;
import com.redmount.template.core.BaseDOLogicDeletion;
import com.redmount.template.core.annotation.RelationData;
import com.redmount.template.core.annotation.Validate;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema;
import java.io.Serializable;
import com.mybatisflex.annotation.*;
import com.redmount.template.core.annotation.RelationedEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * @author Mybatis Generator
 */
@Table("test_teacher")
@Schema(description = "TestTeacher（教师对象）")
@RelationedEntity
@Data
@EqualsAndHashCode(callSuper = true, onlyExplicitlyIncluded = true)
@RelationData(baseDOClass = TestTeacher.class, baseDOMapperClass = TestTeacherMapper.class)
public class TestTeacher extends BaseDOLogicDeletion implements Serializable {
    /**
     * 教师名称
     */
    @Schema(description = "教师名称")
    private String name;

    private static final long serialVersionUID = 1L;
}
