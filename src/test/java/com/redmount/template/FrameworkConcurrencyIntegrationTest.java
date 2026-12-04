package com.redmount.template;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 并发回归: 读并发、写并发、以及"同一对实体并发挂载关系"的幂等性.
 * <p>
 * 这三条对应历史上真实出现过的缺陷(单例字段串号、关系表重复插入), 必须长期守着.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class FrameworkConcurrencyIntegrationTest {

    private static final String NAME_PREFIX = "CC班";
    private static final int READ_COUNT = 120;
    private static final int READ_CONCURRENCY = 40;
    private static final int WRITE_COUNT = 40;
    private static final int WRITE_CONCURRENCY = 20;

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private final ObjectMapper objectMapper = new ObjectMapper();

    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    private final Set<String> createdPks = ConcurrentHashMap.newKeySet();

    @AfterAll
    void tearDown() throws Exception {
        call("DELETE", "/student?conditionRaw=" + enc("name like '" + NAME_PREFIX + "%'"), null);
        call("DELETE", "/class?conditionRaw=" + enc("name like '" + NAME_PREFIX + "%'"), null);
        call("DELETE", "/teacher?conditionRaw=" + enc("name like '" + NAME_PREFIX + "%'"), null);
        // 删实体不会级联删关系表, 清掉测试留下的孤儿关系行
        jdbcTemplate.update("delete from r_test_teacher_t_test_clazz where teacher_pk not in (select pk from test_teacher)"
                + " or clazz_pk not in (select pk from test_clazz)");
    }

    @Test
    @DisplayName("并发读: 关系装载不串号, 无 5xx")
    void concurrentReads() throws Exception {
        List<String> paths = List.of(
                "/class?size=10&relations=students,teachers,info,adviser",
                "/teacher?size=10&relations=classes",
                "/student?size=10&relations=clazz",
                "/class/c1?relations=students.clazz");
        Result result = runConcurrently(READ_COUNT, READ_CONCURRENCY, index -> {
            Resp resp = call("GET", paths.get(index % paths.size()), null);
            return resp.status == 200 && resp.json.get("code").asInt() == 200;
        });
        assertEquals(READ_COUNT, result.success.get(), "读请求失败数: " + result.failures);
    }

    @Test
    @DisplayName("并发写: 各自的 pk 唯一, 无死锁/无 5xx")
    void concurrentWrites() throws Exception {
        Result result = runConcurrently(WRITE_COUNT, WRITE_CONCURRENCY, index -> {
            String name = NAME_PREFIX + "-W" + index;
            Resp resp = call("POST", "/class", "{\"name\":\"" + name + "\",\"nickName\":\"并发写\"}");
            if (resp.status != 200 || resp.json.get("code").asInt() != 200) {
                return false;
            }
            createdPks.add(resp.json.get("data").get("pk").asText());
            return true;
        });
        assertEquals(WRITE_COUNT, result.success.get(), "写请求失败数: " + result.failures);
        assertEquals(WRITE_COUNT, createdPks.size(), "并发创建出现了重复 pk");
    }

    @Test
    @DisplayName("并发给同一对实体挂关系: 关系表只能落一行")
    void concurrentRelationAttach() throws Exception {
        String clazzPk = call("POST", "/class", "{\"name\":\"" + NAME_PREFIX + "-REL\"}")
                .json.get("data").get("pk").asText();
        String teacherPk = call("POST", "/teacher", "{\"name\":\"" + NAME_PREFIX + "-REL-T\"}")
                .json.get("data").get("pk").asText();

        Result result = runConcurrently(20, 20, index -> {
            Resp resp = call("POST", "/teacher/" + teacherPk + "/classes", "{\"pk\":\"" + clazzPk + "\"}");
            return resp.status == 200 && resp.json.get("code").asInt() == 200;
        });
        assertEquals(20, result.success.get(), "并发挂载失败数: " + result.failures);

        Resp teacher = call("GET", "/teacher/" + teacherPk + "?relations=classes", null);
        int matched = 0;
        JsonNode classes = teacher.json.get("data").get("classes");
        if (classes != null && classes.isArray()) {
            for (JsonNode node : classes) {
                if (clazzPk.equals(node.get("pk").asText())) {
                    matched++;
                }
            }
        }
        assertEquals(1, matched, "同一对实体应只有一行关系");
    }

    private record Result(AtomicInteger success, List<String> failures) {
    }

    /**
     * 用固定并发度跑一批请求
     *
     * @param total       总请求数
     * @param concurrency 并发度
     * @param task        按序号执行的任务, 返回是否成功
     */
    private Result runConcurrently(int total, int concurrency, Task task) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(concurrency);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger success = new AtomicInteger();
        List<String> failures = new ArrayList<>();
        try {
            for (int i = 0; i < total; i++) {
                int index = i;
                pool.submit(() -> {
                    try {
                        start.await();
                        if (task.run(index)) {
                            success.incrementAndGet();
                        } else {
                            synchronized (failures) {
                                failures.add("index=" + index + " 非成功响应");
                            }
                        }
                    } catch (Exception e) {
                        synchronized (failures) {
                            failures.add("index=" + index + " " + e.getMessage());
                        }
                    }
                });
            }
            start.countDown();
            pool.shutdown();
            assertTrue(pool.awaitTermination(120, TimeUnit.SECONDS), "并发任务超时");
        } finally {
            pool.shutdownNow();
        }
        return new Result(success, failures);
    }

    @FunctionalInterface
    private interface Task {
        boolean run(int index) throws Exception;
    }

    private static String enc(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private record Resp(int status, JsonNode json) {
    }

    private Resp call(String method, String pathAndQuery, String jsonBody) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + pathAndQuery))
                .timeout(Duration.ofSeconds(30));
        if (jsonBody == null) {
            builder.method(method, HttpRequest.BodyPublishers.noBody());
        } else {
            builder.header("Content-Type", "application/json; charset=UTF-8")
                    .method(method, HttpRequest.BodyPublishers.ofString(jsonBody, StandardCharsets.UTF_8));
        }
        HttpResponse<String> response = client.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        return new Resp(response.statusCode(), objectMapper.readTree(response.body()));
    }
}