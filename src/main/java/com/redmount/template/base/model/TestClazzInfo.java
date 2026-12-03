package com.redmount.template.base.model;

import com.redmount.template.base.repo.TestClazzInfoMapper;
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
@Table(name = "test_clazz_info")
@Schema(description = "TestClazzInfo（班级信息扩展对象）")
@Data
@RelationData(baseDOClass = TestClazzInfo.class, baseDOMapperClass = TestClazzInfoMapper.class)
public class TestClazzInfo extends BaseDO implements Serializable {
    @Column(name = "clazz_pk")
    @Schema(description = "")
    private String clazzPk;

    @Schema(description = "")
    private String introduction;

    @Schema(description = "")
    private String info;

    private static final long serialVersionUID = 1L;
}