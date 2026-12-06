import org.mybatis.generator.api.CommentGenerator;
import org.mybatis.generator.api.IntrospectedColumn;
import org.mybatis.generator.api.IntrospectedTable;
import org.mybatis.generator.api.dom.java.Field;
import org.mybatis.generator.api.dom.java.FullyQualifiedJavaType;
import org.mybatis.generator.api.dom.java.InnerClass;
import org.mybatis.generator.api.dom.java.Method;

import java.util.Properties;
import java.util.Set;

/**
 * MyBatis Generator 2.0 默认会给每个字段打上
 * {@code @Generated(value = "...", date = "...", comments = "...")}，对一个手写的模板项目来说噪音太大，
 * 而且每次生成都会产生时间戳层面的 diff。
 * <p>
 * 这个实现把"加注解"和"加类注释"两类回调全部空实现，注解完全交给 {@link ModelCommentGenerator} 负责。
 */
public class FlexCommentGenerator implements CommentGenerator {

    @Override
    public void addConfigurationProperties(Properties properties) {
        // 不需要任何开关
    }

    @Override
    public void addGeneralMethodAnnotation(Method method, IntrospectedTable introspectedTable,
                                           Set<FullyQualifiedJavaType> imports) {
        // 不生成 @Generated
    }

    @Override
    public void addGeneralMethodAnnotation(Method method, IntrospectedTable introspectedTable,
                                           IntrospectedColumn introspectedColumn,
                                           Set<FullyQualifiedJavaType> imports) {
        // 不生成 @Generated
    }

    @Override
    public void addFieldAnnotation(Field field, IntrospectedTable introspectedTable,
                                   Set<FullyQualifiedJavaType> imports) {
        // 不生成 @Generated
    }

    @Override
    public void addFieldAnnotation(Field field, IntrospectedTable introspectedTable,
                                   IntrospectedColumn introspectedColumn,
                                   Set<FullyQualifiedJavaType> imports) {
        // 不生成 @Generated
    }

    @Override
    public void addClassAnnotation(InnerClass innerClass, IntrospectedTable introspectedTable,
                                   Set<FullyQualifiedJavaType> imports) {
        // 不生成 @Generated
    }

    @Override
    public void addClassAnnotationAndMarkAsDoNotDelete(InnerClass innerClass, IntrospectedTable introspectedTable,
                                                       Set<FullyQualifiedJavaType> imports) {
        // 不生成 @Generated
    }
}