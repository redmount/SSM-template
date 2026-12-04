package com.redmount.template.core.security;

import com.redmount.template.core.exception.ServiceException;
import com.redmount.template.system.model.SysServiceException;
import com.redmount.template.util.NameUtil;
import com.redmount.template.util.ReflectUtil;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 原生 SQL 参数的防护.
 * <p>
 * {@code conditionRaw} 和 {@code orderBy} 都是"把调用方给的字符串拼进 SQL"的入口, 不能简单删掉,
 * 否则复杂查询没法做; 这里对"恶意字符串"做拦截:
 * <ul>
 *   <li>结构层面: 拒绝分号(堆叠语句)、SQL 注释符、反斜杠转义、不闭合的引号、超长内容</li>
 *   <li>内容层面: 拒绝 union、sleep/benchmark 等延时函数、load_file/outfile、系统库与系统变量、
 *       xp_cmdshell、updatexml/extractvalue 等常见注入载荷</li>
 *   <li>orderBy: 只允许"字段名 [asc|desc]"的逗号分隔列表, 且字段必须真实存在于实体上</li>
 * </ul>
 * 被拦下时抛业务异常, 由全局异常处理返回 412 + 明确原因, 同时打 WARN 日志留痕.
 *
 * @author 朱峰
 */
public final class SqlGuard {

    private static final Logger log = LoggerFactory.getLogger(SqlGuard.class);

    /**
     * 原生条件片段的最大长度
     */
    private static final int MAX_RAW_LENGTH = 2000;

    /**
     * 常见注入载荷: 联合查询、延时、读文件、系统库、报错注入、命令执行
     */
    private static final Pattern DANGEROUS_SQL = Pattern.compile(
            "(\\bunion\\b|\\bsleep\\s*\\(|\\bbenchmark\\s*\\(|\\bload_file\\s*\\(|"
                    + "\\binto\\s+(outfile|dumpfile)\\b|\\binformation_schema\\b|\\bperformance_schema\\b|"
                    + "\\bmysql\\s*\\.|\\bxp_cmdshell\\b|\\bupdatexml\\s*\\(|\\bextractvalue\\s*\\(|"
                    + "@@|\\binto\\s+@|\\bprocedure\\s+analyse\\s*\\()",
            Pattern.CASE_INSENSITIVE);

    /**
     * 排序项: 字段名 + 可选方向
     */
    private static final Pattern ORDER_TERM = Pattern.compile(
            "^([A-Za-z_][A-Za-z0-9_]*)(?:\\s+(asc|desc))?$", Pattern.CASE_INSENSITIVE);

    /**
     * 原生条件片段里必须拒绝的字符/序列
     */
    private static final String[] FORBIDDEN_SEQUENCES = {";", "--", "/*", "*/", "#", "\\"};

    private SqlGuard() {
    }

    /**
     * 校验原生 where 片段
     *
     * @param rawCondition 已去掉首尾空白的片段
     * @return 原样返回, 便于链式调用
     * @throws ServiceException 命中拦截规则时抛出
     */
    public static String checkRawCondition(String rawCondition) {
        if (StringUtils.isBlank(rawCondition)) {
            return rawCondition;
        }
        if (rawCondition.length() > MAX_RAW_LENGTH) {
            rejectRaw(rawCondition, "条件片段超过 " + MAX_RAW_LENGTH + " 个字符");
        }
        for (String forbidden : FORBIDDEN_SEQUENCES) {
            if (rawCondition.contains(forbidden)) {
                rejectRaw(rawCondition, "包含不允许的字符或序列: " + forbidden);
            }
        }
        if (!hasBalancedQuote(rawCondition)) {
            rejectRaw(rawCondition, "单引号没有成对闭合");
        }
        if (DANGEROUS_SQL.matcher(rawCondition).find()) {
            rejectRaw(rawCondition, "包含疑似注入的 SQL 片段");
        }
        return rawCondition;
    }

    /**
     * 校验并归一化排序参数.
     * <p>
     * 只接受实体上真实存在的字段, 因此 {@code orderBy} 不再具备拼接任意表达式的可能.
     *
     * @param orderBy    排序参数, 形如 "updated desc" 或 "name asc,created desc"
     * @param modelClass 当前实体的 Model 类
     * @return 归一化后的排序子句; 入参为空时返回 null
     * @throws ServiceException 字段不存在或格式非法时抛出
     */
    public static String checkOrderBy(String orderBy, Class<?> modelClass) {
        if (StringUtils.isBlank(orderBy)) {
            return null;
        }
        String[] terms = orderBy.split(",");
        List<String> normalized = new ArrayList<>();
        for (String term : terms) {
            String trimmed = term.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            Matcher matcher = ORDER_TERM.matcher(trimmed);
            if (!matcher.matches()) {
                rejectOrderBy(orderBy, "只支持 \"字段名 [asc|desc]\" 的形式, 多个字段用逗号分隔");
            }
            String field = matcher.group(1);
            if (!ReflectUtil.containsProperty(modelClass, field)) {
                rejectOrderBy(orderBy, "字段不存在: " + field);
            }
            String direction = matcher.group(2) == null ? "" : " " + matcher.group(2).toLowerCase();
            normalized.add(NameUtil.toUnderline(field) + direction);
        }
        if (normalized.isEmpty()) {
            return null;
        }
        return String.join(",", normalized);
    }

    /**
     * @param text 待检查文本
     * @return 单引号是否成对
     */
    private static boolean hasBalancedQuote(String text) {
        int count = 0;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '\'') {
                count++;
            }
        }
        return count % 2 == 0;
    }

    private static void rejectRaw(String rawCondition, String reason) {
        log.warn("拦截疑似注入的原生条件[{}]: {}", rawCondition, reason);
        SysServiceException exceptionDO = new SysServiceException();
        exceptionDO.setCode(100020);
        exceptionDO.setTitle("原始条件包含危险内容");
        exceptionDO.setMessage("条件片段: " + abbreviate(rawCondition));
        exceptionDO.setReason(reason);
        exceptionDO.setSuggest("conditionRaw 只用于拼接 where 条件(比较、like、in、子查询), "
                + "不要带分号、注释符或 union、sleep、load_file 等语句");
        throw new ServiceException(exceptionDO);
    }

    private static void rejectOrderBy(String orderBy, String reason) {
        log.warn("拦截非法的排序参数[{}]: {}", orderBy, reason);
        SysServiceException exceptionDO = new SysServiceException();
        exceptionDO.setCode(100019);
        exceptionDO.setTitle("排序参数非法");
        exceptionDO.setMessage("orderBy: " + abbreviate(orderBy));
        exceptionDO.setReason(reason);
        exceptionDO.setSuggest("orderBy 只接受实体字段名, 可带 asc/desc, 多个字段用逗号分隔, 如 \"updated desc\"");
        throw new ServiceException(exceptionDO);
    }

    /**
     * 日志与返回值里不要回显超长内容
     *
     * @param text 原文
     * @return 截断后的文本
     */
    private static String abbreviate(String text) {
        return text.length() <= 100 ? text : text.substring(0, 100) + "...";
    }
}