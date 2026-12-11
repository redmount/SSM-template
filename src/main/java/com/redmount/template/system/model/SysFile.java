package com.redmount.template.system.model;

import com.redmount.template.system.repo.SysFileMapper;
import com.redmount.template.core.BaseDO;
import com.redmount.template.core.annotation.RelationData;
import io.swagger.v3.oas.annotations.media.Schema;
import com.redmount.template.core.annotation.RelationalEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import com.mybatisflex.annotation.Column;
import com.mybatisflex.annotation.Table;

/**
 * @author Mybatis Generator
 */
@Table("sys_file")
@Schema(description = "SysFile（）")
@RelationalEntity
@Data
@EqualsAndHashCode(callSuper = true, onlyExplicitlyIncluded = true)
@RelationData(baseDOClass = SysFile.class, baseDOMapperClass = SysFileMapper.class)
public class SysFile extends BaseDO {
    @Column("ori_file_name")
    @Schema(description = "")
    private String oriFileName;

    @Column("server_file_name")
    @Schema(description = "")
    private String serverFileName;

    @Schema(description = "")
    private String suffix;

    @Schema(description = "")
    private Long size;
}
