package com.redmount.template.configurer;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 记录"本次请求的 JSON 里到底出现了哪些字段".
 * <p>
 * 用途: PUT 里 null 表示"强制写库", 但 Jackson/fastjson 反序列化之后, "字段没传"和"传了 null"
 * 在对象上是同一个状态。为了不把"前端漏传一个关系字段"误判成"解绑全部关系", 在进控制器之前
 * 把请求体里出现过的顶层字段名缓存下来, 供保存逻辑判断。
 * <p>
 * 只处理 JSON 请求体, 上传文件等请求原样透传。
 *
 * @author 朱峰
 * @date 2026年12月4日
 */
@Component
public class PresentFieldCapturingFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(PresentFieldCapturingFilter.class);

    /**
     * 请求属性名: 本次请求体里出现过的顶层字段
     */
    public static final String PRESENT_FIELDS_ATTRIBUTE = "redmount.presentFields";

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        if (!isJsonBody(request)) {
            filterChain.doFilter(request, response);
            return;
        }
        byte[] body = request.getInputStream().readAllBytes();
        request.setAttribute(PRESENT_FIELDS_ATTRIBUTE, parseTopLevelFieldNames(body));
        filterChain.doFilter(new CachedBodyRequest(request, body), response);
    }

    private boolean isJsonBody(HttpServletRequest request) {
        String contentType = request.getContentType();
        return contentType != null && contentType.toLowerCase().contains("json");
    }

    private Set<String> parseTopLevelFieldNames(byte[] body) {
        if (body == null || body.length == 0) {
            return Collections.emptySet();
        }
        try {
            String text = new String(body, StandardCharsets.UTF_8).trim();
            if (!text.startsWith("{")) {
                return Collections.emptySet();
            }
            JSONObject jsonObject = JSON.parseObject(text);
            if (jsonObject == null) {
                return Collections.emptySet();
            }
            return new LinkedHashSet<>(jsonObject.keySet());
        } catch (Exception e) {
            // 解析失败不阻断请求, 交给后面的反序列化去报真正的错
            log.debug("请求体字段解析失败: {}", e.getMessage());
            return Collections.emptySet();
        }
    }

    /**
     * 把请求体缓存起来, 让下游还能再读一次
     */
    private static class CachedBodyRequest extends HttpServletRequestWrapper {

        private final byte[] body;

        CachedBodyRequest(HttpServletRequest request, byte[] body) {
            super(request);
            this.body = body;
        }

        @Override
        public ServletInputStream getInputStream() {
            ByteArrayInputStream inputStream = new ByteArrayInputStream(body);
            return new ServletInputStream() {
                @Override
                public boolean isFinished() {
                    return inputStream.available() == 0;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener readListener) {
                    // 同步读取, 不需要实现
                }

                @Override
                public int read() {
                    return inputStream.read();
                }
            };
        }

        @Override
        public BufferedReader getReader() {
            return new BufferedReader(new InputStreamReader(getInputStream(), StandardCharsets.UTF_8));
        }
    }
}