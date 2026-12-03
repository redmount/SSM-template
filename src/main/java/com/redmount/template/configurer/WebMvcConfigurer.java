package com.redmount.template.configurer;

import com.alibaba.fastjson2.support.config.FastJsonConfig;
import com.alibaba.fastjson2.support.spring6.http.converter.FastJsonHttpMessageConverter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.converter.StringHttpMessageConverter;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;

import java.nio.charset.Charset;
import java.util.List;

/**
 * Spring MVC 配置
 * <p>
 * 注意: 此处实现 WebMvcConfigurer 接口而非继承 WebMvcConfigurationSupport,
 * 后者会导致 Spring Boot 的 MVC 自动配置整体失效(静态资源、消息转换器等),
 * swagger-ui 等 webjar 资源也会随之 404。
 *
 * @author 朱峰
 */
@Configuration
public class WebMvcConfigurer implements org.springframework.web.servlet.config.annotation.WebMvcConfigurer {

    /**
     * 当前的运行模式
     */
    @Value("${spring.profiles.active}")
    private String env;

    /**
     * 使用阿里 FastJson 作为 JSON MessageConverter
     * <p>
     * 用 extendMessageConverters 而不是 configureMessageConverters,
     * 以保留 Boot 默认的转换器(String/Resource 等), 仅把 fastjson 提到 JSON 处理的最前面。
     *
     * @param converters MVC转换器
     */
    @Override
    public void extendMessageConverters(List<HttpMessageConverter<?>> converters) {
        FastJsonHttpMessageConverter converter = new FastJsonHttpMessageConverter();
        FastJsonConfig config = new FastJsonConfig();
        // fastjson2 默认不开启循环引用检测, 无需再设置 DisableCircularReferenceDetect
        config.setWriterFilters(new FastJsonPropertyPreFilter());
        converter.setFastJsonConfig(config);
        converter.setDefaultCharset(Charset.forName("UTF-8"));
        // 只接管 JSON, 避免抢占 text/plain 等其它类型的响应
        converter.setSupportedMediaTypes(List.of(MediaType.APPLICATION_JSON));
        // 插到 StringHttpMessageConverter 之后: 既让字符串接口保持纯文本输出,
        // 又确保排在 Jackson 等 JSON 转换器之前, 使 fastjson 的属性过滤器真正生效
        int insertIndex = 0;
        for (int i = 0; i < converters.size(); i++) {
            if (converters.get(i) instanceof StringHttpMessageConverter) {
                insertIndex = i + 1;
                break;
            }
        }
        converters.add(insertIndex, converter);
    }

    /**
     * 解决跨域问题
     *
     * @param registry 跨域注册器
     */
    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/**")
                .allowedOrigins("*")
                .allowedMethods("GET", "HEAD", "POST", "PUT", "DELETE", "OPTIONS", "PATCH")
                .allowCredentials(false).maxAge(3600);
    }

    /**
     * 添加拦截器
     *
     * @param registry 拦截器注册器
     */
    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        if ("dev".equals(env)) {
            // dev模式下,绕过token验证
            registry.addInterceptor(authenticationInterceptor())
                    .addPathPatterns("/**");    // 拦截所有请求，通过判断是否有 @LoginRequired 注解 决定是否需要登录
        }
    }

    @Bean
    public AuthenticationInterceptor authenticationInterceptor() {
        return new AuthenticationInterceptor();
    }
}