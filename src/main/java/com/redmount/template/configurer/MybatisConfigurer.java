package com.redmount.template.configurer;

import com.github.pagehelper.PageInterceptor;
import com.redmount.template.core.ProjectConstant;
import org.apache.commons.lang3.StringUtils;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.session.SqlSessionFactory;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.core.io.support.ResourcePatternResolver;
import tk.mybatis.spring.mapper.MapperScannerConfigurer;

import javax.sql.DataSource;
import java.util.Properties;


/**
 * Mybatis & Mapper & PageHelper 配置
 *
 * @author 朱峰
 * @date 2018年11月12日
 */
@Configuration(proxyBeanMethods = false)
public class MybatisConfigurer {

    @Bean
    public SqlSessionFactory sqlSessionFactoryBean(DataSource dataSource) throws Exception {
        SqlSessionFactoryBean factory = new SqlSessionFactoryBean();
        factory.setDataSource(dataSource);
        factory.setTypeAliasesPackage(ProjectConstant.MODEL_PACKAGE);

        // 配置分页插件，详情请查阅官方文档 https://pagehelper.github.io/docs/howtouse/
        // 分页插件
        Properties properties = new Properties();
        properties.setProperty("pageSizeZero", "true");
        properties.setProperty("offsetAsPageNum", "true");
        properties.setProperty("rowBoundsWithCount", "true");
        // reasonable=false: page 越界时返回空页, 而不是悄悄改成最后一页.
        // 越界被改页会让调用方误以为"还有数据", 分页游标类逻辑容易死循环.
        properties.setProperty("reasonable", "false");
        Interceptor interceptor = new PageInterceptor();
        interceptor.setProperties(properties);
        factory.setPlugins(new Interceptor[]{interceptor});

        // 添加XML目录
        ResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();
        factory.setMapperLocations(resolver.getResources("classpath:mapper/**/*.xml"));
        return factory.getObject();
    }

    @Bean
    public static MapperScannerConfigurer mapperScannerConfigurer() {
        // 必须是 static: 否则配置类会被提前实例化, Spring 会报
        // "Cannot enhance @Configuration bean definition 'mybatisConfigurer' since its singleton instance has been created too early"
        // 同时 MapperScannerConfigurer 也会在 Mapper 扫描完成前就去解析占位符
        MapperScannerConfigurer mapperScannerConfigurer = new MapperScannerConfigurer();
        mapperScannerConfigurer.setSqlSessionFactoryBeanName("sqlSessionFactoryBean");
        String[] strings = {ProjectConstant.MAPPER_PACKAGE, ProjectConstant.BASE_PACKAGE + "/system/repo", ProjectConstant.BASE_PACKAGE + "/repo"};
        mapperScannerConfigurer.setBasePackage(StringUtils.join(strings, ","));
        // 配置通用Mapper，详情请查阅官方文档
        Properties properties = new Properties();
        properties.setProperty("mappers", ProjectConstant.MAPPER_INTERFACE_REFERENCE);
        // insert、update是否判断字符串类型!='' 即 test="str != null"表达式内是否追加 and str != ''
        properties.setProperty("notEmpty", "false");
        properties.setProperty("IDENTITY", "MYSQL");
        mapperScannerConfigurer.setProperties(properties);
        return mapperScannerConfigurer;
    }
}

