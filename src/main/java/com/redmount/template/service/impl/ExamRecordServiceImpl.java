package com.redmount.template.service.impl;

import com.redmount.template.core.AbstractModelService;
import com.redmount.template.model.ExamRecordModel;
import com.redmount.template.service.ExamRecordService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(rollbackFor = Exception.class)
public class ExamRecordServiceImpl extends AbstractModelService<ExamRecordModel> implements ExamRecordService {
}