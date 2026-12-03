package com.redmount.template.system.model;

import com.redmount.template.system.repo.SysFileMapper;
import com.redmount.template.core.BaseDO;
import com.redmount.template.core.annotation.RelationData;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import jakarta.persistence.Column;
import jakarta.persistence.Table;
import java.io.Serializable;

/**
 * @author Mybatis Generator
 */
@Table(name = "sys_file")
@Schema(description = "SysFile（）")
@Data
@RelationData(baseDOClass = SysFile.class, baseDOMapperClass = SysFileMapper.class)
public class SysFile extends BaseDO implements Serializable {
    @Column(name = "ori_file_name")
    @Schema(description = "")
    private String oriFileName;

    @Column(name = "server_file_name")
    @Schema(description = "")
    private String serverFileName;

    @Schema(description = "")
    private String suffix;

    @Schema(description = "")
    private Long size;

    private static final long serialVersionUID = 1L;
}