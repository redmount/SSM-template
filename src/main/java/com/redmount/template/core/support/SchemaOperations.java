package com.redmount.template.core.support;

import com.redmount.template.core.BaseDO;
import com.redmount.template.core.ProjectConstant;
import com.redmount.template.core.annotation.RelationData;
import com.redmount.template.util.ReflectUtil;
import io.swagger.v3.oas.annotations.media.Schema;
import org.apache.commons.lang3.StringUtils;

import java.lang.reflect.Field;
import java.lang.reflect.ParameterizedType;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * 结构导出能力: 把实体类上的注解翻译成"这份实体长什么样"的说明文档.
 *
 * <h2>它负责什么</h2>
 * <ul>
 *     <li>{@link #getSchema()} —— 给 {@code GET /clazz/schema} 用的字段说明书</li>
 *     <li>{@link #genExample} / {@link #genListExample} —— 递归展开关系属性, 生成嵌套结构</li>
 * </ul>
 *
 * <h2>使用样例</h2>
 * <pre>{@code
 * GET /clazz/schema
 * {
 *   "ClazzModel (班级)": {
 *     "name (班级名称)": "String",
 *     "students (学生列表)": [ { "name (学生姓名)": "String" } ]
 *   }
 * }
 * }</pre>
 *
 * <h2>为什么这样拆</h2>
 * <ul>
 *     <li>结构导出是"纯反射 + 纯读取"的一块, 不碰数据库、不碰事务, 与增删改查的耦合度为零.
 *         单独成文件后, 它是全项目最容易安全改动的地方.</li>
 *     <li>它只需要实体的 {@code Class}, 不需要 mapper; 从这里也能看出它和写路径是两回事.</li>
 *     <li>生成逻辑保留原有实现(递归 + 注解描述), 只在外面补了说明:
 *         这块输出被前端当作"字段字典"消费, 改结构等于改 API, 拆分时一个字都不动.</li>
 * </ul>
 *
 * @param <T> 实体 Model 类型
 * @author 朱峰
 */
public interface SchemaOperations<T extends BaseDO> extends ModelServiceSupport<T> {

    /**
     * 取实体注释模型.
     * <p>
     * 顶层键是"类名 (注解描述)"或"类名", 值是该实体的字段说明树.
     * 用 {@link TreeMap} 是为了输出稳定, 方便前端做 diff.
     *
     * @return 带注释的实体模型
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    default SortedMap getSchema() {
        SortedMap<String, Object> mainMap = new TreeMap<>();
        Schema ann = modelClass().getAnnotation(Schema.class);
        if (ann != null && StringUtils.isNotBlank(ann.description())) {
            mainMap.put(modelClass().getSimpleName() + " (" + ann.description() + ")", genExample(modelClass(), true));
        } else {
            mainMap.put(modelClass().getSimpleName(), genExample(modelClass(), true));
        }
        return mainMap;
    }

    /**
     * 生成 List 类型的实体注释实例.
     *
     * @param cls 主类型
     * @return 包含一个实体注释实例的 List
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    default List genListExample(Class cls) {
        List<Object> list = new ArrayList<>();
        list.add(genExample(cls, false));
        return list;
    }

    /**
     * 创建实体的注释实例.
     * <p>
     * 规则:
     * <ul>
     *     <li>只输出"包装类型"字段(基本类型/字符串/日期等), 以及标了 {@link RelationData} 的字段</li>
     *     <li>主键、created、updated 不输出: 它们由后端维护, 前端不需要在表单里看到</li>
     *     <li>{@code isRelation()} 为 true 的属性是"关系描述数据容器", 主实体上不输出</li>
     *     <li>有 {@link Schema} 注解时, 键写成 {@code "字段名 (说明)"}</li>
     * </ul>
     *
     * @param cls        实体类型
     * @param isMainType 是否是主实体. 如果是主实体, 则不产生关系数据的数据模型
     * @return 带注释的实体模型Map
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    default Map genExample(Class cls, boolean isMainType) {
        Schema ann;
        RelationData relationAnn;
        Map<String, Object> map = new HashMap<>();
        StringBuilder description;
        if (cls == List.class) {
            return null;
        }
        List<Field> fieldList = ReflectUtil.getFieldList(cls);
        assert fieldList != null;
        for (Field field : fieldList) {
            description = new StringBuilder();
            ann = field.getAnnotation(Schema.class);
            relationAnn = field.getAnnotation(RelationData.class);
            if (relationAnn != null) {
                if (isMainType && relationAnn.isRelation()) {
                    continue;
                }
            }
            if (ReflectUtil.isWrapType(field)) {
                if (ann != null) {
                    if (field.getName().endsWith(ProjectConstant.PRIMARY_KEY_FIELD_NAME)
                            || field.getName().equals("created") || field.getName().equals("updated")) {
                        continue;
                    }
                    if (relationAnn != null && relationAnn.isRelation()
                            && field.getName().equals(ProjectConstant.PRIMARY_KEY_FIELD_NAME)) {
                        continue;
                    }
                    description.append(field.getType().getSimpleName());
                    map.put(field.getName() + " (" + ann.description() + ")", description.toString());
                }
            } else if (relationAnn != null) {
                if (relationAnn.isRelation() || isMainType) {
                    if (field.getType() == List.class) {
                        if (ann != null) {
                            map.put(field.getName() + " (" + ann.description() + ")",
                                    genListExample((Class) ((ParameterizedType) field.getGenericType()).getActualTypeArguments()[0]));
                        } else {
                            map.put(field.getName(),
                                    genListExample((Class) ((ParameterizedType) field.getGenericType()).getActualTypeArguments()[0]));
                        }
                    } else {
                        if (ann != null) {
                            map.put(field.getName() + " (" + ann.description() + ")", genExample(field.getType(), false));
                        } else {
                            map.put(field.getName(), genExample(field.getType(), false));
                        }
                    }
                }
            }
        }
        return map;
    }
}