package com.redmount.template.controller;

import com.redmount.template.core.AbstractController;
import com.redmount.template.model.ExamRecordModel;
import com.redmount.template.service.ExamRecordService;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/examRecord")
@Tag(name = "考试成绩记录资源")
public class ExamRecordController extends AbstractController<ExamRecordModel> {
    @Autowired
    ExamRecordService service;

    @Override
    public void init() {
        super.service = service;
    }
}