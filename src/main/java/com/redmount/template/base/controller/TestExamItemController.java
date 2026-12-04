package com.redmount.template.base.controller;

import com.redmount.template.core.AbstractController;
import com.redmount.template.base.model.TestExamItem;
import com.redmount.template.base.service.TestExamItemBaseService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

/**
* Created by CodeGenerator on 2026/12/04.
*/
@RestController
@RequestMapping("/testExamItem")
public class TestExamItemController extends AbstractController<TestExamItem> {
    @Autowired
    private TestExamItemBaseService baseService;

    @Override
    public void init() {
        super.service = baseService;
    }
}
