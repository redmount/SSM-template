package com.redmount.template.configurer;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * API 文档配置.
 * <p>
 * 原实现基于 springfox 2.9.2, 该库自 2020 年起停止维护且不兼容 Spring Boot 3+,
 * 此处迁移至 springdoc-openapi 3.x. 文档地址: /swagger-ui.html 与 /v3/api-docs
 *
 * @author 朱峰
 * @date 2018年11月12日
 */
@Configuration
public class Swagger2Configurer {

    /**
     * 当前的运行模式
     */
    @Value("${spring.profiles.active}")
    private String env;

    @Bean
    public OpenAPI createOpenAPI() {
        OpenAPI openAPI = new OpenAPI().info(new Info()
                .title("Springboot利用Swagger构建API文档")
                .description("简单优雅的RESTFul风格，http://github.com/redmount56/SSM-Template")
                .termsOfService("http://github.com/redmount56/SSM-Template")
                .version("1.0"));
        // 非 dev 环境不对外暴露文档
        if (!"dev".equals(env)) {
            openAPI.setServers(java.util.Collections.emptyList());
        }
        return openAPI;
    }
}