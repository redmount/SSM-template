package com.redmount.template;

import com.redmount.template.configurer.ApplicationStartupConfigurer;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 启动类。
 * <p>
 * 接口文档由 springdoc-openapi 自动装配，无需再显式开启 Swagger/Knife4j；
 * Mapper 扫描由 mybatis-spring 的 @MapperScan 完成，替代原先的 tk.mybatis MapperScannerConfigurer。
 *
 * @author 朱峰
 * @date 2018年11月9日
 */
@SpringBootApplication
@EnableScheduling
@EnableAsync
@MapperScan(basePackages = {
        "com.redmount.template.base.repo",
        "com.redmount.template.system.repo",
        "com.redmount.template.repo"
})
public class Application {
    public static void main(String[] args) {
        SpringApplication springApplication = new SpringApplication(Application.class);
        springApplication.addListeners(new ApplicationStartupConfigurer());
        springApplication.run(args);
    }
}