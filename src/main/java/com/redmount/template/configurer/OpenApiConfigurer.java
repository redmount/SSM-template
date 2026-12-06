package com.redmount.template.configurer;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springdoc.core.models.GroupedOpenApi;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 接口文档配置。
 * <p>
 * springfox(Swagger2) 早已停止维护、且不支持 Spring 6/Boot 3+，
 * 这里改用社区标准的 springdoc-openapi 3.x：注解体系为 OpenAPI v3（@Tag / @Operation / @Schema），
 * UI 路径为 /swagger-ui.html（或 /swagger-ui/index.html），OpenAPI 描述文件在 /v3/api-docs。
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

    /**
     * 只暴露打上了 @Tag 的控制器，等价于原先按 @Api 注解筛选
     */
    @Bean
    public GroupedOpenApi documentApi() {
        return GroupedOpenApi.builder()
                .group("SSM-Template")
                .pathsToMatch("/**")
                .build();
    }
}