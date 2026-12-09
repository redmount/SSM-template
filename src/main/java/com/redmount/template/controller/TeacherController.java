package com.redmount.template.controller;

import com.redmount.template.core.AbstractController;
import com.redmount.template.core.Result;
import com.redmount.template.core.annotation.Token;
import com.redmount.template.model.TeacherModel;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.*;

@RequestMapping("/teacher")
@RestController
@Tag(name = "教师资源")
public class TeacherController extends AbstractController<TeacherModel> {

    @Override
    @Token
    @GetMapping("/{pk}")
    public Result<TeacherModel> getAutomatic(@PathVariable String pk, @RequestParam(defaultValue = "") String relations) {
        return super.getAutomatic(pk, relations);
    }
}
