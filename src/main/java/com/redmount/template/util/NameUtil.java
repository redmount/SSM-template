package com.redmount.template.util;

import com.redmount.template.core.exception.ServiceException;
import org.apache.commons.lang3.StringUtils;

import java.net.URL;

public class NameUtil {

    /**
     * 小驼峰转下划线.
     * <p>
     * 原实现依赖 Guava 的 {@code CaseFormat.LOWER_CAMEL.to(LOWER_UNDERSCORE, s)},
     * 为去掉该依赖, 改为本地实现. 对 "adviserPk" -> "adviser_pk", "nickName like '%x%'" -> "nick_name like '%x%'" 等场景行为一致.
     *
     * @param source 小驼峰字符串
     * @return 下划线字符串
     */
    public static String toUnderline(String source) {
        if (StringUtils.isBlank(source)) {
            return source;
        }
        StringBuilder builder = new StringBuilder(source.length() + 4);
        char[] chars = source.toCharArray();
        for (int i = 0; i < chars.length; i++) {
            char c = chars[i];
            if (Character.isUpperCase(c)) {
                boolean hasPrev = builder.length() > 0;
                boolean prevIsLowerOrDigit = hasPrev && (Character.isLowerCase(chars[i - 1]) || Character.isDigit(chars[i - 1]));
                if (hasPrev && prevIsLowerOrDigit && builder.charAt(builder.length() - 1) != '_') {
                    builder.append('_');
                }
                builder.append(Character.toLowerCase(c));
            } else {
                builder.append(c);
            }
        }
        return builder.toString();
    }

    private static void validateConditionString(String condition) {
        // 单引号个数不匹配
        if (StringUtils.countMatches(condition, "'") % 2 != 0) {
            throw new ServiceException(100002);
        }
        // 含注释
        if (StringUtils.contains(condition, "--")) {
            throw new ServiceException(100003);
        }
    }

    public static String transToDBCondition(String condition) {
        validateConditionString(condition);
        StringBuilder stringBuilder = new StringBuilder();
        String[] arr = condition.split("'");
        if (arr.length == 1) {
            return toUnderline(condition);
        }
        for (int i = 0; i < arr.length; i++) {
            if (i % 2 == 0) {
                arr[i] = toUnderline(arr[i]);
                stringBuilder.append(arr[i]);
            } else {
                stringBuilder.append('\'');
                stringBuilder.append(arr[i]);
                stringBuilder.append('\'');
            }
        }
        return stringBuilder.toString();
    }

    /**
     * "file:/home/whf/cn/fh" -> "/home/whf/cn/fh"
     * "jar:file:/home/whf/foo.jar!cn/fh" -> "/home/whf/foo.jar"
     */
    public static String getRootPath(URL url) {
        String fileUrl = url.getFile();
        int pos = fileUrl.indexOf('!');

        if (-1 == pos) {
            return fileUrl;
        }

        return fileUrl.substring(5, pos);
    }

    /**
     * "cn.fh.lightning" -> "cn/fh/lightning"
     *
     * @param name 包全名(包含'.'的)
     * @return 路径全名(包含'/'的)
     */
    public static String dotToSplash(String name) {
        return name.replaceAll("\\.", "/");
    }

    /**
     * "Apple.class" -> "Apple"
     */
    public static String trimExtension(String name) {
        int pos = name.indexOf('.');
        if (-1 != pos) {
            return name.substring(0, pos);
        }

        return name;
    }
}
