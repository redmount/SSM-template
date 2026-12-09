package ${basePackage}.base.controller;

import ${basePackage}.core.AbstractController;
import ${basePackage}.base.model.${modelNameUpperCamel};
import org.springframework.web.bind.annotation.*;

/**
* Created by ${author} on ${date}.
*
* service 由 AbstractController 按泛型自动装配, 这里不需要声明和赋值.
*/
@RestController
@RequestMapping("${baseRequestMapping}")
public class ${modelNameUpperCamel}Controller extends AbstractController<${modelNameUpperCamel}> {
}