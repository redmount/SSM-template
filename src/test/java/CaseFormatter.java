/**
 * 命名风格转换工具, 用于替代原先依赖的 Guava CaseFormat。
 * 仅代码生成器在开发期使用。
 */
public class CaseFormatter {

    /** one_two -> OneTwo */
    public static String lowerUnderscoreToUpperCamel(String s) {
        if (s == null || s.isEmpty()) {
            return s;
        }
        StringBuilder sb = new StringBuilder();
        for (String part : s.split("_")) {
            if (part.isEmpty()) {
                continue;
            }
            sb.append(Character.toUpperCase(part.charAt(0)));
            sb.append(part.substring(1).toLowerCase());
        }
        return sb.toString();
    }

    /** one_two -> oneTwo */
    public static String lowerUnderscoreToLowerCamel(String s) {
        String upper = lowerUnderscoreToUpperCamel(s);
        if (upper == null || upper.isEmpty()) {
            return upper;
        }
        return Character.toLowerCase(upper.charAt(0)) + upper.substring(1);
    }

    /** OneTwo -> oneTwo */
    public static String upperCamelToLowerCamel(String s) {
        if (s == null || s.isEmpty()) {
            return s;
        }
        return Character.toLowerCase(s.charAt(0)) + s.substring(1);
    }

    /** OneTwo -> one_two */
    public static String upperCamelToLowerUnderscore(String s) {
        if (s == null || s.isEmpty()) {
            return s;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isUpperCase(c)) {
                if (i > 0) {
                    sb.append('_');
                }
                sb.append(Character.toLowerCase(c));
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }
}