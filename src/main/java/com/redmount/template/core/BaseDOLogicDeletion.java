package com.redmount.template.core;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.redmount.template.core.annotation.RelationedEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

@RelationedEntity
@Data
@EqualsAndHashCode(callSuper = true, onlyExplicitlyIncluded = true)
public class BaseDOLogicDeletion extends BaseDO {
    /**
     * 逻辑删除标记
     */
    @JsonIgnore
    private Boolean deleted;
}
