package com.redmount.template.core.relation;

import com.redmount.template.core.annotation.RelationData;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 关系图.
 * <p>
 * 把一个 Model 上所有 @RelationData 字段解析成 {@link RelationEdge}, 按类缓存.
 * 读写两侧共用: 读时按路径展开, 写时判断基数与顺序, 接口层用它做白名单校验。
 *
 * @author 朱峰
 * @date 2026年12月4日
 */
@Component
public class RelationGraph {

    @Autowired
    private ModelServiceRegistry modelServiceRegistry;

    /**
     * Model 类 -> (字段名 -> 边)
     */
    private final Map<Class<?>, Map<String, RelationEdge>> edgesCache = new ConcurrentHashMap<>();

    /**
     * 取一个 Model 上所有关系的边
     *
     * @param modelClass Model 类
     * @return 字段名 -> 边, 顺序稳定
     */
    public Map<String, RelationEdge> edgesOf(Class<?> modelClass) {
        if (modelClass == null) {
            return Collections.emptyMap();
        }
        return edgesCache.computeIfAbsent(modelClass, this::buildEdges);
    }

    /**
     * 取某一条边
     *
     * @param modelClass Model 类
     * @param fieldName  字段名
     * @return 对应的边, 不存在返回 null
     */
    public RelationEdge edgeOf(Class<?> modelClass, String fieldName) {
        return edgesOf(modelClass).get(fieldName);
    }

    /**
     * 取一条可写的关系边(接口层的白名单入口)
     *
     * @param modelClass Model 类
     * @param fieldName  字段名
     * @return 可写的边, 不存在或不可写返回 null
     */
    public RelationEdge writableEdgeOf(Class<?> modelClass, String fieldName) {
        RelationEdge edge = edgeOf(modelClass, fieldName);
        if (edge == null || !edge.isWritable()) {
            return null;
        }
        return edge;
    }

    private Map<String, RelationEdge> buildEdges(Class<?> modelClass) {
        Map<String, RelationEdge> edges = new LinkedHashMap<>();
        Class<?> current = modelClass;
        while (current != null && current != Object.class) {
            for (Field field : current.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) || edges.containsKey(field.getName())) {
                    continue;
                }
                RelationData annotation = field.getAnnotation(RelationData.class);
                if (annotation == null) {
                    continue;
                }
                edges.put(field.getName(), toEdge(field, annotation));
            }
            current = current.getSuperclass();
        }
        return Collections.unmodifiableMap(edges);
    }

    private RelationEdge toEdge(Field field, RelationData annotation) {
        RelationCardinality cardinality;
        if (annotation.isRelation()) {
            cardinality = RelationCardinality.RELATION_DATA;
        } else if (annotation.isManyToMany()) {
            cardinality = RelationCardinality.MANY_TO_MANY;
        } else if (annotation.isOneToMany()) {
            cardinality = RelationCardinality.ONE_TO_MANY;
        } else if (StringUtils.isNotBlank(annotation.foreignProperty())) {
            // 一对一, 外键记在主表上(主表知道目标是谁)
            cardinality = RelationCardinality.ONE_TO_ONE_MAIN_HOLDS_KEY;
        } else {
            // 一对一, 外键记在子表上(目标是"我的附属物")
            cardinality = RelationCardinality.ONE_TO_ONE_CHILD_HOLDS_KEY;
        }
        Class<?> targetDOClass = annotation.baseDOClass();
        Class<?> targetModelClass = null;
        if (targetDOClass != null && targetDOClass != Object.class) {
            targetModelClass = modelServiceRegistry.findModelClassByDOClass(targetDOClass);
        }
        return new RelationEdge(field.getName(), field, cardinality,
                annotation.mainProperty(), annotation.foreignProperty(),
                targetDOClass, annotation.baseDOMapperClass(),
                annotation.relationDOClass(), annotation.relationDOMapperClass(),
                targetModelClass);
    }
}