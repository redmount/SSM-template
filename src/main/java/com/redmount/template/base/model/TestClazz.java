package com.redmount.template.base.model;

import com.redmount.template.base.repo.TestClazzMapper;
import com.redmount.template.core.BaseDO;
import com.redmount.template.core.annotation.RelationData;
import com.redmount.template.core.annotation.Validate;
import io.swagger.v3.oas.annotations.media.Schema;
import java.io.Serializable;
import jakarta.persistence.*;
import lombok.Data;

/**
 * @author Mybatis Generator
 */
@Table(name = "test_clazz")
@Schema(description = "TestClazz（班级对象）")
@Data
@RelationData(baseDOClass = TestClazz.class, baseDOMapperClass = TestClazzMapper.class)
public class TestClazz extends BaseDO implements Serializable {
    /**
     * 班级名称
     */
    @Schema(description = "班级名称")
    private String name;

    /**
     * 班主任pk
     */
    @Column(name = "adviser_pk")
    @Schema(description = "班主任pk")
    private String adviserPk;

    @Column(name = "nick_name")
    @Schema(description = "")
    private String nickName;

    @Schema(description = "")
    private String detail;

    private static final long serialVersionUID = 1L;
}