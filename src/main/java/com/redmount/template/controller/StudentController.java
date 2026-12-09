package com.redmount.template.controller;

import com.redmount.template.core.AbstractController;
import com.redmount.template.model.StudentModel;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/student")
@Tag(name = "学生资源")
public class StudentController extends AbstractController<StudentModel> {
}
