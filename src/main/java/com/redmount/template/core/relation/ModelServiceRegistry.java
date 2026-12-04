package com.redmount.template.core.relation;

import com.redmount.template.core.AbstractModelService;
import com.redmount.template.core.ModelService;
import com.redmount.template.core.annotation.RelationData;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.BeansException;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationContextAware;
import org.springframework.core.GenericTypeResolver;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

/**
 * Model 与 ModelService 的登记表.
 * <p>
 * 保存嵌套对象时, 子对象如果是 Model(而不是裸 DO), 就需要它自己的 Service 来保存,
 * 才能继续往下展开它自己的关系. 这里负责"给定 Model 类, 找到对应 Service"。
 *
 * @author 朱峰
 * @date 2026年12月4日
 */
@Component
public class ModelServiceRegistry implements ApplicationContextAware {

    private static final Logger log = LoggerFactory.getLogger(ModelServiceRegistry.class);

    private ApplicationContext applicationContext;

    /**
     * Model 类 -> 它的 Service
     */
    private Map<Class<?>, ModelService<?>> serviceByModelClass;

    /**
     * DO 类 -> 它的 Model 类(仅当存在独立的 Model 时)
     */
    private Map<Class<?>, Class<?>> modelClassByDOClass;

    @Override
    public void setApplicationContext(ApplicationContext applicationContext) throws BeansException {
        this.applicationContext = applicationContext;
    }

    /**
     * 按 Model 类取对应的 Service
     *
     * @param modelClass Model 类
     * @return 对应的 Service, 没有则返回 null
     */
    public ModelService<?> findByModelClass(Class<?> modelClass) {
        return services().get(modelClass);
    }

    /**
     * 按 DO 类取对应的 Model 类(用于判断这个目标能不能继续往下展开)
     *
     * @param doClass DO 类
     * @return 对应的 Model 类, 没有则返回 null
     */
    public Class<?> findModelClassByDOClass(Class<?> doClass) {
        return modelClasses().get(doClass);
    }

    private Map<Class<?>, ModelService<?>> services() {
        if (serviceByModelClass == null) {
            scan();
        }
        return serviceByModelClass;
    }

    private Map<Class<?>, Class<?>> modelClasses() {
        if (modelClassByDOClass == null) {
            scan();
        }
        return modelClassByDOClass;
    }

    private synchronized void scan() {
        if (serviceByModelClass != null) {
            return;
        }
        Map<Class<?>, ModelService<?>> byModel = new HashMap<>();
        Map<Class<?>, Class<?>> byDO = new HashMap<>();
        Map<String, ModelService> beans = applicationContext.getBeansOfType(ModelService.class);
        for (ModelService<?> bean : beans.values()) {
            Class<?> modelClass = GenericTypeResolver.resolveTypeArgument(AopUtils.getTargetClass(bean), AbstractModelService.class);
            if (modelClass == null) {
                continue;
            }
            byModel.putIfAbsent(modelClass, bean);
            RelationData modelAnnotation = modelClass.getAnnotation(RelationData.class);
            if (modelAnnotation == null
                    || modelAnnotation.baseDOClass() == null
                    || modelAnnotation.baseDOClass() == Object.class
                    || modelAnnotation.baseDOClass() == modelClass) {
                // 裸 DO(自己指向自己)不算独立的 Model
                continue;
            }
            byDO.putIfAbsent(modelAnnotation.baseDOClass(), modelClass);
        }
        serviceByModelClass = byModel;
        modelClassByDOClass = byDO;
        log.info("关系图登记完成: {} 个 ModelService, {} 个 DO 有独立 Model", byModel.size(), byDO.size());
    }
}