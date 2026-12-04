package com.redmount.template.core.query;

import com.redmount.template.core.exception.ServiceException;
import org.apache.commons.lang3.StringUtils;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 条件字符串解析器.
 * <p>
 * 支持写法:
 * <pre>
 *   name = '一班'
 *   nickName like '班%'
 *   adviser.name like '李%'
 *   teachers.name in ('李四','王五')
 *   students.name is 略...
 *   name = '一班' and adviser.name != '李四'
 * </pre>
 * 只支持 and 连接的简单比较式: 不支持 or、括号、函数、子查询等写法,
 * 遇到这些直接抛业务异常, 不做"猜你想表达什么"的降级.
 * <p>
 * 解析结果不包含任何 SQL 文本, 值也不参与拼接, 后续由
 * {@link ConditionQueryBuilder} 通过 tk.mybatis 的结构化 API 落地.
 *
 * @author 朱峰
 */
public final class ConditionParser {

    /**
     * 路径 + 运算符 + 值
     */
    private static final Pattern ATOM_PATTERN = Pattern.compile(
            "^([A-Za-z_][A-Za-z0-9_]*(?:\\.[A-Za-z_][A-Za-z0-9_]*)*)\\s*"
                    + "(not\\s+like|not\\s+in|>=|<=|!=|<>|=|>|<|like|in)\\s*(.*)$",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern NUMBER_PATTERN = Pattern.compile("^-?\\d+(\\.\\d+)?$");

    private ConditionParser() {
    }

    /**
     * 解析条件字符串
     *
     * @param condition 条件字符串(小驼峰属性名, 关系字段用 "." 连接)
     * @return 条件原子列表, 空条件返回空列表
     */
    public static List<ConditionAtom> parse(String condition) {
        List<ConditionAtom> atoms = new ArrayList<>();
        if (StringUtils.isBlank(condition)) {
            return atoms;
        }
        validateChars(condition);
        for (String segment : splitByAnd(condition)) {
            String trimmed = segment.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            atoms.add(parseAtom(trimmed));
        }
        return atoms;
    }

    /**
     * 基本字符校验: 凡是能拼出注释/多语句/转义序列的字符一律拒绝
     *
     * @param condition 条件字符串
     */
    private static void validateChars(String condition) {
        if (condition.contains(";") || condition.contains("--") || condition.contains("/*")
                || condition.contains("*/") || condition.contains("#") || condition.contains("\\")) {
            throw new ServiceException(100013);
        }
        int quoteCount = 0;
        for (int i = 0; i < condition.length(); i++) {
            if (condition.charAt(i) == '\'') {
                quoteCount++;
            }
        }
        if (quoteCount % 2 != 0) {
            throw new ServiceException(100013);
        }
    }

    /**
     * 按顶层 and 切分, 单引号内的 and 不切; 出现 or 或括号直接报错
     *
     * @param condition 条件字符串
     * @return 每个原子条件的文本
     */
    private static List<String> splitByAnd(String condition) {
        List<String> segments = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inQuote = false;
        int i = 0;
        while (i < condition.length()) {
            char c = condition.charAt(i);
            if (!inQuote) {
                if (matchesWord(condition, i, "and")) {
                    segments.add(current.toString());
                    current.setLength(0);
                    i += 3;
                    continue;
                }
                if (matchesWord(condition, i, "or")) {
                    throw new ServiceException(100013);
                }
            }
            if (c == '\'') {
                inQuote = !inQuote;
            }
            current.append(c);
            i++;
        }
        segments.add(current.toString());
        return segments;
    }

    /**
     * 判断指定位置是否是一个完整的单词(前后为空白或边界), 大小写不敏感
     *
     * @param source 源字符串
     * @param index  起始位置
     * @param word   单词
     * @return 是否匹配
     */
    private static boolean matchesWord(String source, int index, String word) {
        int end = index + word.length();
        if (end > source.length()) {
            return false;
        }
        if (!source.regionMatches(true, index, word, 0, word.length())) {
            return false;
        }
        boolean leftBoundary = index == 0 || Character.isWhitespace(source.charAt(index - 1));
        boolean rightBoundary = end == source.length() || Character.isWhitespace(source.charAt(end));
        return leftBoundary && rightBoundary;
    }

    /**
     * 解析单个原子条件
     *
     * @param atomText 原子条件文本
     * @return 条件原子
     */
    private static ConditionAtom parseAtom(String atomText) {
        Matcher matcher = ATOM_PATTERN.matcher(atomText);
        if (!matcher.matches()) {
            throw new ServiceException(100013);
        }
        List<String> path = Arrays.asList(matcher.group(1).split("\\."));
        for (String segment : path) {
            if (StringUtils.isBlank(segment)) {
                throw new ServiceException(100013);
            }
        }
        String operatorText = matcher.group(2).toLowerCase().replaceAll("\\s+", " ");
        String valueText = matcher.group(3).trim();
        ConditionAtom.Operator operator = toOperator(operatorText);
        if (operator == ConditionAtom.Operator.IN || operator == ConditionAtom.Operator.NOT_IN) {
            return new ConditionAtom(path, operator, parseValueList(valueText));
        }
        if (valueText.isEmpty()) {
            throw new ServiceException(100013);
        }
        return new ConditionAtom(path, operator, List.of(parseSingleValue(valueText)));
    }

    private static ConditionAtom.Operator toOperator(String text) {
        switch (text) {
            case "=":
                return ConditionAtom.Operator.EQ;
            case "!=":
            case "<>":
                return ConditionAtom.Operator.NE;
            case ">":
                return ConditionAtom.Operator.GT;
            case ">=":
                return ConditionAtom.Operator.GE;
            case "<":
                return ConditionAtom.Operator.LT;
            case "<=":
                return ConditionAtom.Operator.LE;
            case "like":
                return ConditionAtom.Operator.LIKE;
            case "not like":
                return ConditionAtom.Operator.NOT_LIKE;
            case "in":
                return ConditionAtom.Operator.IN;
            case "not in":
                return ConditionAtom.Operator.NOT_IN;
            default:
                throw new ServiceException(100011);
        }
    }

    /**
     * 解析 in (...) 的值列表
     *
     * @param text 形如 ('a','b',1) 的文本
     * @return 值列表
     */
    private static List<String> parseValueList(String text) {
        if (!text.startsWith("(") || !text.endsWith(")")) {
            throw new ServiceException(100013);
        }
        String inner = text.substring(1, text.length() - 1).trim();
        if (inner.isEmpty()) {
            throw new ServiceException(100013);
        }
        List<String> values = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inQuote = false;
        for (int i = 0; i < inner.length(); i++) {
            char c = inner.charAt(i);
            if (c == '\'') {
                inQuote = !inQuote;
                current.append(c);
                continue;
            }
            if (c == ',' && !inQuote) {
                values.add(parseSingleValue(current.toString().trim()));
                current.setLength(0);
                continue;
            }
            current.append(c);
        }
        if (inQuote) {
            throw new ServiceException(100013);
        }
        values.add(parseSingleValue(current.toString().trim()));
        return values;
    }

    /**
     * 解析单个值: 要么是单引号包裹的字符串, 要么是数字
     *
     * @param text 值文本
     * @return 值
     */
    private static String parseSingleValue(String text) {
        if (text.isEmpty()) {
            throw new ServiceException(100013);
        }
        if (text.length() >= 2 && text.charAt(0) == '\'' && text.charAt(text.length() - 1) == '\'') {
            String inner = text.substring(1, text.length() - 1);
            if (inner.contains("'")) {
                throw new ServiceException(100013);
            }
            return inner;
        }
        if (NUMBER_PATTERN.matcher(text).matches()) {
            return text;
        }
        throw new ServiceException(100013);
    }
}
