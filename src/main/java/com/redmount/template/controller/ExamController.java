package com.redmount.template.controller;

import com.redmount.template.core.AbstractController;
import com.redmount.template.model.ExamModel;
import com.redmount.template.service.ExamService;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RequestMapping("/exam")
@RestController
@Tag(name = "考试资源")
public class ExamController extends AbstractController<ExamModel> {
    @Autowired
    ExamService service;

    @Override
    public void init() {
        super.service = service;
    }
}