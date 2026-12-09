package com.redmount.template.core;

import com.google.common.base.CaseFormat;
import com.mybatisflex.annotation.Table;
import com.redmount.template.core.annotation.RelationData;
import org.apache.commons.lang3.StringUtils;

import java.lang.reflect.Field;
import java.lang.reflect.ParameterizedType;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 条件里的"关联路径"解析器.
 * <p>
 * 让 condition 不只作用于主表, 也能作用于关联表, 写法是属性路径:
 * <pre>
 * /clazz?condition=adviser.name like '%李%'                班主任姓李的班级
 * /clazz?condition=students.name like '%王%'                有王姓学生的班级
 * /clazz?condition=teachers.exams.name like '%期中%'       任课老师参与过期中考试的班级
 * /exam?condition=records.student.clazz.name = '高一(1)班'  指定班级的考试
 * </pre>
 * 原理: 路径前缀是关系属性, 逐级解析出目标表的表名/连接键, 再把整段谓词改写成
 * 逐层嵌套的 {@code exists(...)} 子查询. 用 exists 而不是 join, 是为了不让一对多
 * 把主表行撑成多行(那样分页和 count 都会错).
 * <p>
 * 路径解析不出来(属性名写错、不是关系字段)时原样保留, 和以前的行为一致.
 *
 * @author 朱峰
 */
public class RelationConditionResolver {

    /**
     * 主键列名
     */
    private static final String PK_COLUMN = "pk";

    /**
     * 带路径的谓词: a.b.c op value
     */
    private static final Pattern PREDICATE = Pattern.compile(
            "(?<![\\w.])([A-Za-z_][A-Za-z0-9_]*(?:\\.[A-Za-z_][A-Za-z0-9_]*)+)\\s*"
                    + "(not\\s+like|like|not\\s+in|in|>=|<=|<>|!=|=|>|<)\\s*"
                    + "(\\([^()]*\\)|'[^']*'|\"[^\"]*\"|[A-Za-z0-9_@.\\-]+)",
            Pattern.CASE_INSENSITIVE);

    /**
     * 带路径的空值判断: a.b is null / is not null
     */
    private static final Pattern NULL_PREDICATE = Pattern.compile(
            "(?<![\\w.])([A-Za-z_][A-Za-z0-9_]*(?:\\.[A-Za-z_][A-Za-z0-9_]*)*)\\s+is\\s+(not\\s+)?null",
            Pattern.CASE_INSENSITIVE);

    private RelationConditionResolver() {
    }

    /**
     * 把条件中的关联路径改写成 exists 子查询
     *
     * @param modelClass 主实体的 Model 类(关系字段声明在这里)
     * @param condition  已经转成下划线列名形式的条件串
     * @return 改写后的条件串
     */
    public static String resolve(Class<?> modelClass, String condition) {
        if (StringUtils.isBlank(condition) || modelClass == null) {
            return condition;
        }
        String result = rewriteNullPredicates(modelClass, condition);
        return rewritePredicates(modelClass, result);
    }

    private static String rewriteNullPredicates(Class<?> modelClass, String condition) {
        Matcher matcher = NULL_PREDICATE.matcher(condition);
        StringBuilder builder = new StringBuilder();
        while (matcher.find()) {
            String path = matcher.group(1);
            String notNull = matcher.group(2) == null ? "" : "not null";
            String replacement;
            if (path.indexOf('.') < 0) {
                // 只写关系名: adviser is null —— 判断"有没有这条关系"
                replacement = buildRelationExistence(modelClass, path, matcher.group(2) == null);
            } else {
                replacement = buildExists(modelClass, path,
                        alias -> alias + "." + leafColumn(path) + " is " + notNull);
            }
            matcher.appendReplacement(builder, Matcher.quoteReplacement(
                    replacement == null ? matcher.group() : replacement));
        }
        matcher.appendTail(builder);
        return builder.toString();
    }

    /**
     * 构造"关系存在/不存在"的判断
     * <p>
     * 一对一且外键挂在主表上时, 直接判主表那一列是否为空(最快);
     * 其它情形(一对多、多对多、外键在子表)用 exists / not exists.
     *
     * @param modelClass 主实体 Model 类
     * @param relationName 关系属性名
     * @param isNull true 表示 is null(没有关系), false 表示 is not null
     * @return SQL 片段, 关系名解析不出来时返回 null
     */
    private static String buildRelationExistence(Class<?> modelClass, String relationName, boolean isNull) {
        Field field = relationField(modelClass, relationName);
        if (field == null) {
            return null;
        }
        RelationData annotation = field.getAnnotation(RelationData.class);
        if (annotation == null || annotation.isRelation()) {
            return null;
        }
        if (!annotation.isOneToMany() && !annotation.isManyToMany()
                && StringUtils.isNotBlank(annotation.foreignProperty())) {
            // 外键在主表: 主表.<外键列> is null / is not null
            return mainTableName(modelClass) + "." + column(annotation.foreignProperty())
                    + (isNull ? " is null" : " is not null");
        }
        String exists = buildExists(modelClass, relationName + ".pk", alias -> "1 = 1");
        if (exists == null) {
            return null;
        }
        return isNull ? "not " + exists : exists;
    }

    private static String rewritePredicates(Class<?> modelClass, String condition) {
        Matcher matcher = PREDICATE.matcher(condition);
        StringBuilder builder = new StringBuilder();
        while (matcher.find()) {
            String path = matcher.group(1);
            String operator = matcher.group(2);
            String value = matcher.group(3);
            String replacement = buildExists(modelClass, path,
                    alias -> alias + "." + leafColumn(path) + " " + operator + " " + value);
            matcher.appendReplacement(builder, Matcher.quoteReplacement(
                    replacement == null ? matcher.group() : replacement));
        }
        matcher.appendTail(builder);
        return builder.toString();
    }

    /**
     * 把 order by 中的关系路径改写成标量子查询
     * <p>
     * 支持形如 {@code 关系属性.字段} 的排序写法:
     * <pre>
     * /clazz?orderBy=adviser.name                    按班主任姓名排班级
     * /clazz?orderBy=adviser.name desc,pk asc        关系列与主表列混排
     * /exam?orderBy=clazz.name                       按考试所属班级名排
     * </pre>
     * 只接受一对一关系: 一对多、多对多无法唯一确定一行, 排序没有确定含义, 直接返回 null
     * 让调用方报错。生成的表达式形如
     * {@code (select ro1.name from test_teacher ro1 where ro1.pk = test_clazz.adviser_pk and ro1.deleted = 0)},
     * 多级路径会逐层嵌套。子表若支持逻辑删除, 条件里自动排除已删除行。
     *
     * @param modelClass 主实体 Model 类(关系字段声明在这里)
     * @param orderPath  排序路径, 形如 adviser.name
     * @return 可直接放进 order by 的标量子查询, 路径不成立时返回 null
     */
    public static String buildOrderExpression(Class<?> modelClass, String orderPath) {
        if (StringUtils.isBlank(orderPath) || modelClass == null) {
            return null;
        }
        String path = orderPath.trim();
        if (path.indexOf('.') < 0) {
            return null;
        }
        String[] segments = path.split("\\.");
        String snakeColumn = toSnakeColumn(segments[segments.length - 1]);
        if (StringUtils.isBlank(snakeColumn)) {
            return null;
        }
        List<String> relationPath = new ArrayList<>(Arrays.asList(segments).subList(0, segments.length - 1));
        Class<?> leafDOClass = resolveLeafDO(modelClass, relationPath);
        if (leafDOClass == null || !hasColumn(leafDOClass, snakeColumn)) {
            return null;
        }
        if (!allUniqueRelation(modelClass, relationPath)) {
            return null;
        }
        int[] seq = {0};
        return buildScalarSubquery(modelClass, relationPath, 0, mainTableName(modelClass), snakeColumn, seq);
    }

    /**
     * 关系路径上的每一跳都必须是一对一
     */
    private static boolean allUniqueRelation(Class<?> owner, List<String> relationPath) {
        for (String relationName : relationPath) {
            Field field = relationField(owner, relationName);
            if (field == null) {
                return false;
            }
            RelationData annotation = field.getAnnotation(RelationData.class);
            if (annotation == null || annotation.isRelation()
                    || annotation.isOneToMany() || annotation.isManyToMany()) {
                return false;
            }
            owner = declaredTarget(field);
        }
        return true;
    }

    /**
     * 沿关系路径构造标量子查询
     *
     * @param owner         当前跳的起点 Model 类
     * @param relationPath  关系属性路径
     * @param index         当前跳下标
     * @param parentRef     父表引用(表名或子查询别名)
     * @param leafColumn    最内层取值的列名
     * @param seq           别名序号
     * @return 标量子查询片段, 路径不成立时返回 null
     */
    private static String buildScalarSubquery(Class<?> owner, List<String> relationPath, int index,
                                             String parentRef, String leafColumn, int[] seq) {
        if (index >= relationPath.size()) {
            return null;
        }
        Field field = relationField(owner, relationPath.get(index));
        if (field == null) {
            return null;
        }
        RelationData annotation = field.getAnnotation(RelationData.class);
        if (annotation == null || annotation.isRelation()) {
            return null;
        }
        Class<?> targetModel = declaredTarget(field);
        String targetTable = tableName(annotation.baseDOClass());
        boolean isLast = index == relationPath.size() - 1;
        String alias = "ro" + (++seq[0]);

        String selection;
        if (isLast) {
            selection = alias + "." + leafColumn;
        } else {
            selection = buildScalarSubquery(targetModel, relationPath, index + 1, alias, leafColumn, seq);
            if (selection == null) {
                return null;
            }
        }

        String joinCondition;
        if (StringUtils.isNotBlank(annotation.mainProperty())) {
            // 外键在子表
            joinCondition = alias + "." + column(annotation.mainProperty()) + " = " + parentRef + "." + PK_COLUMN;
        } else if (StringUtils.isNotBlank(annotation.foreignProperty())) {
            // 外键在主表
            joinCondition = alias + "." + PK_COLUMN + " = " + parentRef + "." + column(annotation.foreignProperty());
        } else {
            return null;
        }
        String alive = hasColumn(annotation.baseDOClass(), "deleted") ? " and " + alias + ".deleted = 0" : "";
        return "(select " + selection + " from " + targetTable + " " + alias
                + " where " + joinCondition + alive + ")";
    }

    /**
     * 列名归一成下划线形式: 已经是下划线的原样小写, 驼峰转下划线
     */
    private static String toSnakeColumn(String name) {
        if (StringUtils.isBlank(name)) {
            return null;
        }
        return name.indexOf('_') >= 0 ? name.toLowerCase() : column(name);
    }

    /**
     * 谓词构造器: 拿到目标表的别名, 产出最内层的判断
     */
    private interface LeafPredicate {
        String sql(String targetAlias);
    }

    /**
     * 沿关系路径构造嵌套的 exists 子查询
     *
     * @param modelClass 起点 Model 类
     * @param path       形如 adviser.name / teachers.exams.name
     * @param leaf       最内层谓词
     * @return exists 片段, 路径不成立时返回 null
     */
    private static String buildExists(Class<?> modelClass, String path, LeafPredicate leaf) {
        String[] segments = path.split("\\.");
        if (segments.length < 2) {
            return null;
        }
        List<String> relationPath = new ArrayList<>(Arrays.asList(segments).subList(0, segments.length - 1));
        // 路径能走通、且最后一段确实是目标表的列, 才改写; 否则原样保留, 让数据库报错信息可读
        Class<?> leafDOClass = resolveLeafDO(modelClass, relationPath);
        if (leafDOClass == null || !hasColumn(leafDOClass, leafColumn(path))) {
            return null;
        }
        int[] seq = {0};
        return buildHop(modelClass, relationPath, 0, mainTableName(modelClass), leaf, seq);
    }

    /**
     * 沿关系路径走到最后一跳, 返回目标表的 DO 类
     */
    private static Class<?> resolveLeafDO(Class<?> modelClass, List<String> relationPath) {
        Class<?> owner = modelClass;
        Class<?> leafDOClass = null;
        for (String relationName : relationPath) {
            Field field = relationField(owner, relationName);
            if (field == null) {
                return null;
            }
            RelationData annotation = field.getAnnotation(RelationData.class);
            if (annotation == null || annotation.isRelation()) {
                return null;
            }
            leafDOClass = annotation.baseDOClass();
            owner = declaredTarget(field);
        }
        return leafDOClass;
    }

    /**
     * 判断 DO 上是否有该列(含继承来的 pk/created/updated)
     */
    private static boolean hasColumn(Class<?> doClass, String snakeColumn) {
        String camel = CaseFormat.LOWER_UNDERSCORE.to(CaseFormat.LOWER_CAMEL, snakeColumn);
        for (Class<?> current = doClass; current != null && current != Object.class; current = current.getSuperclass()) {
            for (Field field : current.getDeclaredFields()) {
                if (field.getName().equals(camel)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static String buildHop(Class<?> owner, List<String> relationPath, int index,
                                   String parentRef, LeafPredicate leaf, int[] seq) {
        if (index >= relationPath.size()) {
            return null;
        }
        String relationName = relationPath.get(index);
        Field field = relationField(owner, relationName);
        if (field == null) {
            return null;
        }
        RelationData annotation = field.getAnnotation(RelationData.class);
        if (annotation == null || annotation.isRelation()) {
            return null;
        }
        Class<?> targetModel = declaredTarget(field);
        String targetTable = tableName(annotation.baseDOClass());
        boolean isLast = index == relationPath.size() - 1;
        String alias = "rc" + (++seq[0]);

        String inner;
        if (isLast) {
            inner = leaf.sql(alias);
        } else {
            inner = buildHop(targetModel, relationPath, index + 1, alias, leaf, seq);
            if (inner == null) {
                return null;
            }
        }

        if (annotation.isManyToMany()) {
            String relationAlias = "rr" + (++seq[0]);
            String relationTable = tableName(annotation.relationDOClass());
            return "exists(select 1 from " + relationTable + " " + relationAlias
                    + " where " + relationAlias + "." + column(annotation.mainProperty())
                    + " = " + parentRef + "." + PK_COLUMN
                    + " and exists(select 1 from " + targetTable + " " + alias
                    + " where " + alias + "." + PK_COLUMN
                    + " = " + relationAlias + "." + column(annotation.foreignProperty())
                    + " and " + inner + "))";
        }
        if (StringUtils.isNotBlank(annotation.mainProperty())) {
            // 外键在子表
            return "exists(select 1 from " + targetTable + " " + alias
                    + " where " + alias + "." + column(annotation.mainProperty())
                    + " = " + parentRef + "." + PK_COLUMN
                    + " and " + inner + ")";
        }
        if (StringUtils.isNotBlank(annotation.foreignProperty())) {
            // 外键在主表
            return "exists(select 1 from " + targetTable + " " + alias
                    + " where " + alias + "." + PK_COLUMN
                    + " = " + parentRef + "." + column(annotation.foreignProperty())
                    + " and " + inner + ")";
        }
        return null;
    }

    /**
     * 取路径最后一段在目标表里的列名(路径在改写前已转成下划线形式)
     */
    private static String leafColumn(String path) {
        return path.substring(path.lastIndexOf('.') + 1);
    }

    /**
     * 沿继承链找关系字段
     */
    private static Field relationField(Class<?> clazz, String name) {
        for (Class<?> current = clazz; current != null && current != Object.class; current = current.getSuperclass()) {
            try {
                Field field = current.getDeclaredField(name);
                if (field.getAnnotation(RelationData.class) != null) {
                    return field;
                }
                return null;
            } catch (NoSuchFieldException ignored) {
                // 继续往父类找
            }
        }
        return null;
    }

    /**
     * 关系属性的目标类型: List&lt;T&gt; 取 T, 否则取属性类型
     */
    private static Class<?> declaredTarget(Field field) {
        if (field.getGenericType() instanceof ParameterizedType parameterizedType) {
            java.lang.reflect.Type argument = parameterizedType.getActualTypeArguments()[0];
            if (argument instanceof Class<?> clazz) {
                return clazz;
            }
        }
        return field.getType();
    }

    /**
     * 主表的表名: 主实体的 Model 类上没有 @Table, 用它的 DO 父类
     */
    private static String mainTableName(Class<?> modelClass) {
        Class<?> current = modelClass;
        while (current != null && current != Object.class) {
            Table table = current.getAnnotation(Table.class);
            if (table != null && StringUtils.isNotBlank(table.value())) {
                return table.value();
            }
            current = current.getSuperclass();
        }
        return CaseFormat.UPPER_CAMEL.to(CaseFormat.LOWER_UNDERSCORE, modelClass.getSimpleName());
    }

    private static String tableName(Class<?> doClass) {
        Table table = doClass.getAnnotation(Table.class);
        if (table != null && StringUtils.isNotBlank(table.value())) {
            return table.value();
        }
        return CaseFormat.UPPER_CAMEL.to(CaseFormat.LOWER_UNDERSCORE, doClass.getSimpleName());
    }

    private static String column(String javaFieldName) {
        return CaseFormat.LOWER_CAMEL.to(CaseFormat.LOWER_UNDERSCORE, javaFieldName);
    }
}