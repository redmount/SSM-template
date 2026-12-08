package com.redmount.template.base.service.impl;

import com.redmount.template.base.repo.TestExamRecordMapper;
import com.redmount.template.base.model.TestExamRecord;
import com.redmount.template.base.service.TestExamRecordBaseService;
import com.redmount.template.core.AbstractModelService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import jakarta.annotation.Resource;


/**
 * Created by CodeGenerator on 2026/12/07.
 * @author CodeGenerator
 * @date 2026/12/07
 */
@Service
@Transactional(rollbackFor = Exception.class)
public class TestExamRecordBaseServiceImpl extends AbstractModelService<TestExamRecord> implements TestExamRecordBaseService {
}
