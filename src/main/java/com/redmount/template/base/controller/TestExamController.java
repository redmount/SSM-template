package com.redmount.template.base.controller;

import com.redmount.template.core.AbstractController;
import com.redmount.template.base.model.TestExam;
import com.redmount.template.base.service.TestExamBaseService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

/**
* Created by CodeGenerator on 2026/12/07.
*/
@RestController
@RequestMapping("/testExam")
public class TestExamController extends AbstractController<TestExam> {
    @Autowired
    private TestExamBaseService baseService;

    @Override
    public void init() {
        super.service = baseService;
    }
}
