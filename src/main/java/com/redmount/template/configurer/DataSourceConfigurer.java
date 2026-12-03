package com.redmount.template.configurer;

import com.alibaba.druid.pool.DruidDataSource;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Druid 数据源装配。
 * Boot 4 不再提供 druid 官方 starter 的兼容版本, 因此手工创建 DruidDataSource,
 * 属性直接绑定 spring.datasource.*
 */
@Configuration
public class DataSourceConfigurer {

    @Bean(initMethod = "init", destroyMethod = "close")
    @ConfigurationProperties(prefix = "spring.datasource")
    public DruidDataSource dataSource() {
        return new DruidDataSource();
    }
}