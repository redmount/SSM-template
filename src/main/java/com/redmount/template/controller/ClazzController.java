package com.redmount.template.controller;

import com.redmount.template.core.AbstractController;
import com.redmount.template.model.ClazzModel;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RequestMapping("/clazz")
@RestController
@Tag(name = "班级资源")
public class ClazzController extends AbstractController<ClazzModel> {
}
