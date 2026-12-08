package com.redmount.template.base.controller;

import com.redmount.template.core.AbstractController;
import com.redmount.template.base.model.RTestExamTTestTeacher;
import com.redmount.template.base.service.RTestExamTTestTeacherBaseService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

/**
* Created by CodeGenerator on 2026/12/07.
*/
@RestController
@RequestMapping("/rTestExamTTestTeacher")
public class RTestExamTTestTeacherController extends AbstractController<RTestExamTTestTeacher> {
    @Autowired
    private RTestExamTTestTeacherBaseService baseService;

    @Override
    public void init() {
        super.service = baseService;
    }
}
