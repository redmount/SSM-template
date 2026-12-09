package com.redmount.template.core;

import com.google.common.base.CaseFormat;
import com.redmount.template.core.annotation.RelationData;
import com.redmount.template.core.exception.ServiceException;
import com.redmount.template.util.ReflectUtil;
import org.apache.commons.lang3.StringUtils;

import java.lang.reflect.Field;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 条件片段的守门人
 * <p>
 * 前端传来的 {@code condition} 最终会拼进 SQL, 所以进入解析器之前先过两道:
 * <ol>
 *     <li>不能为空 —— 空条件等于无条件, 在删除语义下就是整表删除</li>
 *     <li>出现的标识符必须是本表、直接关联表或关系属性的名字</li>
 * </ol>
 * <p>
 * <b>边界说明</b>: 这里只做"名字能不能认出来"的校验, 不做"这个条件会不会命中全表"的语义判断。
 * {@code 1=1}、{@code pk is not null} 这类恒真条件在语法上完全合法, 静态分析判断不出来。
 * 真要拦, 只能在执行前用 {@code count} 比对命中行数与全表行数, 那是另一层的事。
 * <p>
 * 关联路径只校验最后一段的名字是否属于某张可达的表: 白名单是所有可达表字段的并集,
 * 不做"这个字段到底属于路径上哪张表"的逐跳核对。跳转本身的合法性由
 * {@link RelationConditionResolver} 在改写时保证。
 *
 * @author 朱峰
 */
public final class ConditionGuard {

    /**
     * 字符串字面量: 单双引号都算, 内容不参与标识符扫描
     */
    private static final Pattern LITERAL = Pattern.compile("'(?:[^']|'')*'|\"(?:[^\"]|\"\")*\"");

    /**
     * 标识符, 支持 a.b.c 形式的关联路径
     */
    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*(?:\\.[A-Za-z_][A-Za-z0-9_]*)*");

    /**
     * SQL 关键字与常见函数名, 命中时跳过
     */
    private static final Set<String> KEYWORDS = Set.of(
            "and", "or", "not", "in", "is", "null", "like", "between", "true", "false",
            "exists", "select", "from", "where", "as", "on", "join", "left", "right",
            "inner", "outer", "group", "by", "having", "order", "limit", "offset",
            "case", "when", "then", "else", "end", "distinct", "union", "all", "any",
            "now", "curdate", "curtime", "date", "time", "timestamp", "interval",
            "count", "sum", "avg", "min", "max", "lower", "upper", "length",
            "concat", "coalesce", "ifnull", "substring", "trim", "abs", "round", "cast");

    private ConditionGuard() {
    }

    /**
     * 删除场景的条件校验: 非空 + 字段白名单
     *
     * @param condition  前端传来的条件
     * @param modelClass 当前业务实体类型
     */
    public static void validateForDelete(String condition, Class<?> modelClass) {
        if (StringUtils.isBlank(condition)) {
            throw new ServiceException(ProjectConstant.ERROR_CODE_CONDITION_ILLEGAL,
                    "条件删除必须提供 condition, 不接受无条件删除");
        }
        String cleaned = LITERAL.matcher(condition).replaceAll(" ");
        Set<String> allowed = allowedNames(modelClass);
        Matcher matcher = IDENTIFIER.matcher(cleaned);
        while (matcher.find()) {
            String token = matcher.group();
            // 函数调用: 标识符后面紧跟左括号
            if (matcher.end() < cleaned.length() && cleaned.charAt(matcher.end()) == '(') {
                continue;
            }
            if (KEYWORDS.contains(token.toLowerCase(Locale.ROOT))) {
                continue;
            }
            String leaf = token.contains(".")
                    ? token.substring(token.lastIndexOf('.') + 1)
                    : token;
            if (allowed.contains(leaf.toLowerCase(Locale.ROOT))) {
                continue;
            }
            throw new ServiceException(ProjectConstant.ERROR_CODE_CONDITION_ILLEGAL,
                    "条件中出现无法识别的字段: " + token);
        }
    }

    /**
     * 收集"本表 + 直接关联表"的全部字段名(驼峰与下划线两种写法都收)
     *
     * @param modelClass 当前业务实体类型
     * @return 允许出现的名字集合
     */
    private static Set<String> allowedNames(Class<?> modelClass) {
        Set<String> names = new HashSet<>();
        RelationData self = modelClass.getAnnotation(RelationData.class);
        Class<?> mainDo = (self != null && self.baseDOClass() != Object.class)
                ? self.baseDOClass()
                : modelClass;
        collectColumns(mainDo, names);

        List<Field> fields = ReflectUtil.getFieldList(modelClass);
        for (Field field : fields) {
            RelationData relation = field.getAnnotation(RelationData.class);
            if (relation == null) {
                continue;
            }
            // 关系属性名本身可以出现在路径里, 如 adviser.name 的 adviser
            names.add(field.getName().toLowerCase(Locale.ROOT));
            if (relation.baseDOClass() != Object.class) {
                collectColumns(relation.baseDOClass(), names);
            }
            if (relation.relationDOClass() != Object.class) {
                collectColumns(relation.relationDOClass(), names);
            }
        }
        return names;
    }

    /**
     * 把一张表的字段名按驼峰和下划线两种形式放进集合
     *
     * @param doClass 目标 DO
     * @param names   收集容器
     */
    private static void collectColumns(Class<?> doClass, Set<String> names) {
        for (Field field : ReflectUtil.getFieldList(doClass)) {
            String camel = field.getName();
            names.add(camel.toLowerCase(Locale.ROOT));
            names.add(CaseFormat.LOWER_CAMEL.to(CaseFormat.LOWER_UNDERSCORE, camel).toLowerCase(Locale.ROOT));
        }
        names.add(ProjectConstant.PRIMARY_KEY_FIELD_NAME);
        names.add("created");
        names.add("updated");
        names.add(ProjectConstant.TOMSTONED_FIELD);
    }
}