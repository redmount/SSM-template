package com.redmount.template.util;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * 统一的 JSON 工具类。
 * <p>
 * Spring Boot 4 默认使用 Jackson 3，这里复用其 JsonMapper，不再引入第三方的 JSON 实现。
 *
 * @author 朱峰
 */
public final class JsonUtil {

    private static final ObjectMapper MAPPER = JsonMapper.builder().build();

    private JsonUtil() {
    }

    /**
     * 对象转 JSON 字符串
     *
     * @param value 待转换对象
     * @return JSON 字符串
     */
    public static String toJson(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return MAPPER.writeValueAsString(value);
        } catch (RuntimeException e) {
            throw new IllegalStateException("JSON 序列化失败", e);
        }
    }
}