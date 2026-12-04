package com.redmount.template;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 框架层接口回归: 关系装载、分页、条件、注入防护、错误语义、鉴权.
 * <p>
 * 起真实 Tomcat + 真实 MySQL, 走完整 HTTP 链路(过滤器/拦截器/异常处理都在链上), 自己造数据自己清理.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class FrameworkApiIntegrationTest {

    private static final String NAME_PREFIX = "IT班";

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private final ObjectMapper objectMapper = new ObjectMapper();

    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    private String clazzPk;
    private String studentPk;
    private String teacherPk;

    @BeforeAll
    void setUp() throws Exception {
        Resp clazz = call("POST", "/class", "{\"name\":\"" + NAME_PREFIX + "-A\",\"nickName\":\"集成测试班\"}");
        assertEquals(200, clazz.status);
        clazzPk = clazz.json.get("data").get("pk").asText();

        Resp teacher = call("POST", "/teacher", "{\"name\":\"" + NAME_PREFIX + "-T\"}");
        teacherPk = teacher.json.get("data").get("pk").asText();

        Resp student = call("POST", "/student", "{\"name\":\"" + NAME_PREFIX + "-S1\",\"clazzPk\":\"" + clazzPk + "\"}");
        studentPk = student.json.get("data").get("pk").asText();
    }

    @AfterAll
    void tearDown() throws Exception {
        call("DELETE", "/teacher/" + teacherPk + "/classes/" + clazzPk, null);
        call("DELETE", "/student?conditionRaw=" + enc("name like '" + NAME_PREFIX + "%'"), null);
        call("DELETE", "/class?conditionRaw=" + enc("name like '" + NAME_PREFIX + "%'"), null);
        call("DELETE", "/teacher?conditionRaw=" + enc("name like '" + NAME_PREFIX + "%'"), null);
        // 删实体不会级联删关系表, 清掉测试留下的孤儿关系行
        jdbcTemplate.update("delete from r_test_teacher_t_test_clazz where teacher_pk not in (select pk from test_teacher)"
                + " or clazz_pk not in (select pk from test_clazz)");
    }

    @Test
    @Order(1)
    @DisplayName("列表: 默认分页与 total")
    void list() throws Exception {
        Resp res = call("GET", "/class?size=3", null);
        assertEquals(200, res.status);
        assertEquals(3, res.json.get("data").get("list").size());
        assertTrue(res.json.get("data").get("total").asInt() >= 1);
    }

    @Test
    @Order(2)
    @DisplayName("单条 + 一层关系: students / adviser")
    void getWithRelations() throws Exception {
        Resp res = call("GET", "/class/" + clazzPk + "?relations=students,adviser", null);
        assertEquals(200, res.status);
        JsonNode students = res.json.get("data").get("students");
        assertNotNull(students);
        assertEquals(1, students.size());
        assertEquals(NAME_PREFIX + "-S1", students.get(0).get("name").asText());
        // 没挂班主任时字段为 null(序列化时被省略), 不应出现空壳对象
        JsonNode adviser = res.json.get("data").get("adviser");
        assertTrue(adviser == null || adviser.isNull());
    }

    @Test
    @Order(3)
    @DisplayName("多层关系: students.clazz 能继续展开")
    void getWithNestedRelations() throws Exception {
        Resp res = call("GET", "/class/" + clazzPk + "?relations=students.clazz", null);
        JsonNode nested = res.json.get("data").get("students").get(0).get("clazz");
        assertNotNull(nested);
        assertEquals(clazzPk, nested.get("pk").asText());
    }

    @Test
    @Order(4)
    @DisplayName("一对一反向: 学生身上取 clazz")
    void getFromStudentSide() throws Exception {
        Resp res = call("GET", "/student/" + studentPk + "?relations=clazz", null);
        assertEquals(clazzPk, res.json.get("data").get("clazz").get("pk").asText());
    }

    @Test
    @Order(5)
    @DisplayName("多对多: 挂载 / 读取 / 解除")
    void manyToMany() throws Exception {
        Resp added = call("POST", "/teacher/" + teacherPk + "/classes", "{\"pk\":\"" + clazzPk + "\"}");
        assertEquals(200, added.status);

        Resp teacher = call("GET", "/teacher/" + teacherPk + "?relations=classes", null);
        List<String> pks = fieldPks(teacher.json.get("data"), "classes");
        assertTrue(pks.contains(clazzPk), "多对多关系应能读回: " + pks);

        assertEquals(200, call("DELETE", "/teacher/" + teacherPk + "/classes/" + clazzPk, null).status);
        Resp after = call("GET", "/teacher/" + teacherPk + "?relations=classes", null);
        assertFalse(fieldPks(after.json.get("data"), "classes").contains(clazzPk));
    }

    @Test
    @Order(6)
    @DisplayName("关系名拼错 / 用标量字段当关系: 报 100010")
    void invalidRelations() throws Exception {
        assertEquals(100010, call("GET", "/class/" + clazzPk + "?relations=nosuch", null).json.get("exception").get("code").asInt());
        assertEquals(100010, call("GET", "/class/" + clazzPk + "?relations=name", null).json.get("exception").get("code").asInt());
    }

    @Test
    @Order(7)
    @DisplayName("分页归一: size=0 取默认 10 条, page 越界返回空列表, size 超上限被截断")
    void pagination() throws Exception {
        assertEquals(10, call("GET", "/class?size=0", null).json.get("data").get("list").size());
        assertEquals(0, call("GET", "/class?page=9999&size=10", null).json.get("data").get("list").size());
        assertTrue(call("GET", "/class?size=9999", null).json.get("data").get("pageSize").asInt() <= 200);
    }

    @Test
    @Order(8)
    @DisplayName("conditionRaw: 合法片段可用, 注入载荷被拦")
    void conditionRaw() throws Exception {
        Resp ok = call("GET", "/class?conditionRaw=" + enc("name like '" + NAME_PREFIX + "%'"), null);
        assertEquals(200, ok.status);
        assertTrue(ok.json.get("data").get("total").asInt() >= 1);

        assertEquals(100020, call("GET", "/class?conditionRaw=" + enc("1=1 or sleep(2)"), null).json.get("exception").get("code").asInt());
        assertEquals(100020, call("GET", "/class?conditionRaw=" + enc("1=1; drop table test_clazz"), null).json.get("exception").get("code").asInt());
        assertEquals(100020, call("GET", "/class?conditionRaw=" + enc("1=1 union select 1"), null).json.get("exception").get("code").asInt());
    }

    @Test
    @Order(9)
    @DisplayName("orderBy: 字段白名单, 表达式被拦")
    void orderBy() throws Exception {
        assertEquals(200, call("GET", "/class?orderBy=" + enc("name desc"), null).status);
        assertEquals(100019, call("GET", "/class?orderBy=" + enc("(select sleep(1))"), null).json.get("exception").get("code").asInt());
        assertEquals(100019, call("GET", "/class?orderBy=nosuchfield", null).json.get("exception").get("code").asInt());
    }

    @Test
    @Order(10)
    @DisplayName("无条件删除被拦, 条件删除只删命中行")
    void deleteByCondition() throws Exception {
        assertEquals(100016, call("DELETE", "/class", null).json.get("exception").get("code").asInt());
        Resp res = call("DELETE", "/student?conditionRaw=" + enc("name = '" + NAME_PREFIX + "-S1'"), null);
        assertEquals(200, res.status);
        assertEquals(1, res.json.get("data").asInt());
        // 还原一条供后续用例使用
        studentPk = call("POST", "/student", "{\"name\":\"" + NAME_PREFIX + "-S1\",\"clazzPk\":\"" + clazzPk + "\"}")
                .json.get("data").get("pk").asText();
    }

    @Test
    @Order(11)
    @DisplayName("PATCH 只改传入字段, 未传字段保持原值")
    void createAndPatch() throws Exception {
        assertEquals(200, call("PATCH", "/class/" + clazzPk, "{\"nickName\":\"改过的别名\"}").status);
        JsonNode read = call("GET", "/class/" + clazzPk, null).json.get("data");
        assertEquals("改过的别名", read.get("nickName").asText());
        assertEquals(NAME_PREFIX + "-A", read.get("name").asText());
    }

    @Test
    @Order(12)
    @DisplayName("PUT 全量保存 / 计数")
    void putAndCount() throws Exception {
        Resp saved = call("PUT", "/class",
                "{\"pk\":\"" + clazzPk + "\",\"name\":\"" + NAME_PREFIX + "-A\",\"nickName\":\"全量保存\"}");
        assertEquals(200, saved.status);
        assertEquals(1, call("GET", "/class/count?conditionRaw=" + enc("pk = '" + clazzPk + "'"), null)
                .json.get("data").asInt());
    }

    @Test
    @Order(13)
    @DisplayName("错误语义: 记录不存在 / 路径不存在 / 方法不支持")
    void errorSemantics() throws Exception {
        assertEquals(100017, call("GET", "/class/not-exist-pk", null).json.get("exception").get("code").asInt());
        assertEquals(404, call("GET", "/nope", null).status);
        assertEquals(405, call("PUT", "/class/" + clazzPk, null).status);
    }

    @Test
    @Order(14)
    @DisplayName("schema 在 dev 环境可访问")
    void schema() throws Exception {
        Resp res = call("GET", "/class/schema", null);
        assertEquals(200, res.status);
        assertTrue(res.json.get("data").isObject());
    }

    @Test
    @Order(15)
    @DisplayName("多对多的关系描述数据: 写入后能随关系一起带出")
    void relationData() throws Exception {
        String rdClazz = call("POST", "/class", "{\"name\":\"" + NAME_PREFIX + "-RD\"}")
                .json.get("data").get("pk").asText();
        String rdTeacher = call("POST", "/teacher", "{\"name\":\"" + NAME_PREFIX + "-RD-T\"}")
                .json.get("data").get("pk").asText();

        assertEquals(200, call("POST", "/teacher/" + rdTeacher + "/classes",
                "{\"pk\":\"" + rdClazz + "\"}").status);
        Resp updated = call("PATCH", "/teacher/" + rdTeacher + "/classes/" + rdClazz,
                "{\"name\":\"数学\",\"count\":2}");
        assertEquals(200, updated.status);

        Resp teacher = call("GET", "/teacher/" + rdTeacher + "?relations=classes", null);
        JsonNode target = null;
        JsonNode classes = teacher.json.get("data").get("classes");
        if (classes != null && classes.isArray()) {
            for (JsonNode node : classes) {
                if (rdClazz.equals(node.get("pk").asText())) {
                    target = node;
                }
            }
        }
        assertNotNull(target, "关系目标应存在");
        assertNotNull(target.get("course"), "关系描述数据应随关系带出");
        assertEquals("数学", target.get("course").get("name").asText());
    }

    private record Resp(int status, JsonNode json) {
    }

    private static String enc(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    /**
     * 取实体上某个列表关系里的 pk, 关系为空时 JSON 里该字段会被省略
     */
    private static List<String> fieldPks(JsonNode entity, String field) {
        List<String> pks = new ArrayList<>();
        JsonNode array = entity == null ? null : entity.get(field);
        if (array != null && array.isArray()) {
            array.forEach(node -> pks.add(node.get("pk").asText()));
        }
        return pks;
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
        String body = response.body();
        assertFalse(body == null || body.isEmpty(), method + " " + pathAndQuery + " 响应为空");
        return new Resp(response.statusCode(), objectMapper.readTree(body));
    }
}