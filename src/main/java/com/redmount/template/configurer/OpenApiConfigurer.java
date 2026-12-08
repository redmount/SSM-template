package com.redmount.template.configurer;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 接口文档配置。
 * <p>
 * 文档由 springdoc 按 OpenAPI 规范自动生成：描述文件在 /v3/api-docs，
 * 交互式界面由 Scalar 渲染，浏览器访问 /scalar。
 * <p>
 * 这里刻意不定义 {@code GroupedOpenApi}: 只有一个文档源，分组没有意义，
 * 而定义分组会让 springdoc 额外注册 /v3/api-docs/{group} 路由，
 * 把一些不存在的分组名当成路由去解析，平白多出一层入口和一堆异常。
 *
 * @author 朱峰
 * @date 2018年11月12日
 */
@Configuration
public class OpenApiConfigurer {

    /**
     * API 基本信息
     */
    @Bean
    public OpenAPI ssmTemplateOpenAPI() {
        return new OpenAPI().info(new Info()
                .title("SSM-Template API 文档")
                .description("简单优雅的 RESTful 风格，http://github.com/redmount56/SSM-Template")
                .termsOfService("http://github.com/redmount56/SSM-Template")
                .version("1.0"));
    }
}