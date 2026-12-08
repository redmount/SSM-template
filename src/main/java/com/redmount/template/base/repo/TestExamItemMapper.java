package com.redmount.template.base.repo;

import com.redmount.template.base.model.TestExamItem;
import com.redmount.template.core.Mapper;
import org.apache.ibatis.annotations.CacheNamespace;

@CacheNamespace
public interface TestExamItemMapper extends Mapper<TestExamItem> {
}
