package com.redmount.template.base.service.impl;

import com.redmount.template.base.repo.TestExamItemMapper;
import com.redmount.template.base.model.TestExamItem;
import com.redmount.template.base.service.TestExamItemBaseService;
import com.redmount.template.core.AbstractModelService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import jakarta.annotation.Resource;


/**
 * Created by CodeGenerator on 2026/12/04.
 * @author CodeGenerator
 * @date 2026/12/04
 */
@Service
@Transactional(rollbackFor = Exception.class)
public class TestExamItemBaseServiceImpl extends AbstractModelService<TestExamItem> implements TestExamItemBaseService {
}
