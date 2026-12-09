package com.redmount.template.controller;

import com.redmount.template.core.AbstractController;
import com.redmount.template.model.ExamRecordModel;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RequestMapping("/examRecord")
@RestController
@Tag(name = "考试成绩记录资源")
public class ExamRecordController extends AbstractController<ExamRecordModel> {
}