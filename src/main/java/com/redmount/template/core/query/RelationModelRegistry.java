package com.redmount.template.core.query;

import com.redmount.template.core.BaseDO;
import com.redmount.template.core.ProjectConstant;
import com.redmount.template.core.annotation.RelationData;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.stereotype.Component;

import java.lang.reflect.Modifier;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * DO 与 Model 的映射注册表.
 * <p>
 * 关系字段只声明在 Model 子类上(DO 上只有类级 @RelationData),
 * 所以 "从 A 关系跳到 B 之后还能不能再往下走" 取决于 B 这个 DO 有没有对应的 Model 类.
 * 启动时扫描一遍带类级 @RelationData 的类, 建运行期映射, 避免每次查询都反射扫描.
 *
 * @author 朱峰
 */
@Component
public class RelationModelRegistry {

    private final Logger logger = LoggerFactory.getLogger(RelationModelRegistry.class);

    private final Map<Class<?>, Class<?>> modelByDOClass = new HashMap<>();

    @PostConstruct
    public void scan() {
        ClassPathScanningCandidateComponentProvider provider = new ClassPathScanningCandidateComponentProvider(false);
        provider.addIncludeFilter(new AnnotationTypeFilter(RelationData.class));
        Set<BeanDefinition> candidates = provider.findCandidateComponents(ProjectConstant.BASE_PACKAGE);
        for (BeanDefinition candidate : candidates) {
            Class<?> clazz;
            try {
                clazz = Class.forName(candidate.getBeanClassName());
            } catch (ClassNotFoundException e) {
                logger.warn("关系模型扫描时无法加载类: {}", candidate.getBeanClassName());
                continue;
            }
            if (Modifier.isAbstract(clazz.getModifiers()) || Modifier.isInterface(clazz.getModifiers())) {
                continue;
            }
            RelationData annotation = clazz.getAnnotation(RelationData.class);
            if (annotation == null || annotation.baseDOClass() == Object.class) {
                continue;
            }
            // DO 自身也带类级 @RelationData(baseDOClass = 自己), 这里只登记真正的 Model 子类
            if (clazz.equals(annotation.baseDOClass())) {
                continue;
            }
            if (!BaseDO.class.isAssignableFrom(clazz)) {
                continue;
            }
            Class<?> exists = modelByDOClass.get(annotation.baseDOClass());
            if (exists != null && !exists.equals(clazz)) {
                logger.warn("DO {} 对应多个Model: {} / {}, 使用前者", annotation.baseDOClass().getName(),
                        exists.getName(), clazz.getName());
                continue;
            }
            modelByDOClass.put(annotation.baseDOClass(), clazz);
        }
        logger.info("关系模型注册表初始化完成, 共 {} 条", modelByDOClass.size());
    }

    /**
     * 取 DO 对应的 Model 类
     *
     * @param doClass DO 类
     * @return 对应的 Model 类, 没有则返回 null
     */
    public Class<?> getModel(Class<?> doClass) {
        return modelByDOClass.get(doClass);
    }
}
