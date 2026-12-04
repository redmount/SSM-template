package com.redmount.template;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterAll;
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
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 框架层写路径回归: 新增 / 全量改 / 增量改 / 关系挂载与解除 / 关系描述数据 / 不存在的主键.
 * <p>
 * 每个用例自己造数据(名字统一带 WP 前缀), 结束统一按前缀清库, 不依赖执行顺序.
 * 这里是后续把写路径从 AbstractModelService 拆出去的安全网, 语义以 README 9.x 的约定为准.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class FrameworkWritePathIntegrationTest {

    private static final String P = "WP";

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private final ObjectMapper objectMapper = new ObjectMapper();

    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    @AfterAll
    void tearDown() throws Exception {
        call("DELETE", "/student?conditionRaw=" + enc("name like '" + P + "%'"), null);
        call("DELETE", "/class?conditionRaw=" + enc("name like '" + P + "%'"), null);
        call("DELETE", "/teacher?conditionRaw=" + enc("name like '" + P + "%'"), null);
        // 删实体不会级联删关系表 / 一对一附表, 清掉本类留下的孤儿行
        jdbcTemplate.update("delete from r_test_teacher_t_test_clazz"
                + " where teacher_pk not in (select pk from test_teacher) or clazz_pk not in (select pk from test_clazz)");
        jdbcTemplate.update("delete from test_clazz_info where clazz_pk not in (select pk from test_clazz)"
                + " or (clazz_pk is null and introduction like ?)", P + "%");
    }

    // ---------------------------------------------------------------- 新增

    @Test
    @Order(1)
    @DisplayName("POST: 内嵌一对一(外键在主表)会先存子对象再回填外键")
    void postWithOneToOne() throws Exception {
        String pk = createClazz("1", "\"adviser\":{\"name\":\"" + P + "-1-T\"}");

        String adviserPk = jdbcTemplate.queryForObject(
                "select adviser_pk from test_clazz where pk = ?", String.class, pk);
        assertNotNull(adviserPk, "adviser_pk 应被写入");
        assertEquals(P + "-1-T", jdbcTemplate.queryForObject(
                "select name from test_teacher where pk = ?", String.class, adviserPk));

        Resp got = call("GET", "/class/" + pk + "?relations=adviser", null);
        assertEquals(P + "-1-T", got.json.get("data").get("adviser").get("name").asText());
    }

    @Test
    @Order(2)
    @DisplayName("POST: 内嵌一对多列表会全部挂到父下")
    void postWithOneToMany() throws Exception {
        String pk = createClazz("2", "\"students\":[{\"name\":\"" + P + "-2-S1\"},{\"name\":\"" + P + "-2-S2\"}]");

        assertEquals(2, countStudents(pk));
        Resp got = call("GET", "/class/" + pk + "?relations=students", null);
        assertEquals(2, got.json.get("data").get("students").size());
    }

    @Test
    @Order(3)
    @DisplayName("POST: 内嵌多对多时目标对象不存在会先被创建, 再建关系行")
    void postWithManyToManyCreatingTarget() throws Exception {
        String pk = createClazz("3", "\"teachers\":[{\"name\":\"" + P + "-3-T\"}]");

        Resp got = call("GET", "/class/" + pk + "?relations=teachers", null);
        JsonNode teachers = got.json.get("data").get("teachers");
        assertNotNull(teachers, "teachers 应能读回");
        assertEquals(1, teachers.size());
        assertEquals(P + "-3-T", teachers.get(0).get("name").asText());
        assertNotNull(teachers.get(0).get("pk").asText());
    }

    @Test
    @Order(4)
    @DisplayName("POST: 即使 body 带了 pk 也强制新增, 不覆盖已有记录")
    void postAlwaysInserts() throws Exception {
        String origin = createClazz("4-原", null);
        Resp created = call("POST", "/class", "{\"pk\":\"" + origin + "\",\"name\":\"" + P + "-4-新\"}");
        assertEquals(200, created.status);
        String newPk = created.json.get("data").get("pk").asText();
        assertNotEquals(origin, newPk, "POST 应生成新主键");
        assertEquals(P + "-4-原", jdbcTemplate.queryForObject("select name from test_clazz where pk = ?", String.class, origin));
    }

    // ---------------------------------------------------------------- 全量改(PUT)

    @Test
    @Order(5)
    @DisplayName("PUT: 关系字段没出现在 body 时, 一对一外键列保留(不能顺手清掉)")
    void putKeepsAbsentRelationKey() throws Exception {
        String pk = createClazz("5", "\"nickName\":\"旧昵称\",\"adviser\":{\"name\":\"" + P + "-5-T\"}");
        String adviserPk = jdbcTemplate.queryForObject("select adviser_pk from test_clazz where pk = ?", String.class, pk);
        assertNotNull(adviserPk);

        Resp updated = call("PUT", "/class", "{\"pk\":\"" + pk + "\",\"name\":\"" + P + "-5-改\"}");
        assertEquals(200, updated.status, updated.json.toString());

        assertEquals(P + "-5-改", jdbcTemplate.queryForObject("select name from test_clazz where pk = ?", String.class, pk));
        assertEquals(adviserPk, jdbcTemplate.queryForObject("select adviser_pk from test_clazz where pk = ?", String.class, pk));
        // 全量覆盖的固有代价: 没传的标量列被写成 NULL
        assertNull(jdbcTemplate.queryForObject("select nick_name from test_clazz where pk = ?", String.class, pk));
    }

    @Test
    @Order(6)
    @DisplayName("PUT: created 不应被整行覆盖清空")
    void putKeepsCreated() throws Exception {
        String pk = createClazz("6", null);
        Object created = jdbcTemplate.queryForObject("select created from test_clazz where pk = ?", Object.class, pk);
        assertNotNull(created);

        assertEquals(200, call("PUT", "/class", "{\"pk\":\"" + pk + "\",\"name\":\"" + P + "-6-改\"}").status);
        assertNotNull(jdbcTemplate.queryForObject("select created from test_clazz where pk = ?", Object.class, pk),
                "PUT 是整行覆盖, created 必须由框架保住, 不能被写成 NULL");
    }

    @Test
    @Order(7)
    @DisplayName("PUT: 显式 null 解除一对一, 目标实体本身不删")
    void putNullClearsOneToOne() throws Exception {
        String pk = createClazz("7", "\"adviser\":{\"name\":\"" + P + "-7-T\"}");
        String adviserPk = jdbcTemplate.queryForObject("select adviser_pk from test_clazz where pk = ?", String.class, pk);

        assertEquals(200, call("PUT", "/class", "{\"pk\":\"" + pk + "\",\"name\":\"" + P + "-7\",\"adviser\":null}").status);

        assertNull(jdbcTemplate.queryForObject("select adviser_pk from test_clazz where pk = ?", String.class, pk));
        assertNotNull(jdbcTemplate.queryForObject("select name from test_teacher where pk = ?", String.class, adviserPk),
                "解除关系不应删除教师");
    }

    @Test
    @Order(8)
    @DisplayName("PUT: 显式 null 解除一对多, 子行保留且外键被摘空")
    void putNullClearsOneToMany() throws Exception {
        String pk = createClazz("8", "\"students\":[{\"name\":\"" + P + "-8-S1\"},{\"name\":\"" + P + "-8-S2\"}]");
        assertEquals(2, countStudents(pk));

        assertEquals(200, call("PUT", "/class", "{\"pk\":\"" + pk + "\",\"name\":\"" + P + "-8\",\"students\":null}").status);

        assertEquals(0, countStudents(pk));
        assertEquals(2, jdbcTemplate.queryForObject(
                "select count(*) from test_student where name like ?", Integer.class, P + "-8-S%"));
    }

    @Test
    @Order(9)
    @DisplayName("PUT: 主键不存在时报 100014")
    void putMissingPk() throws Exception {
        Resp res = call("PUT", "/class", "{\"pk\":\"" + UUID.randomUUID() + "\",\"name\":\"" + P + "-9\"}");
        assertEquals(100014, bizCode(res), res.json.toString());
    }

    // ---------------------------------------------------------------- 增量改(PATCH)

    @Test
    @Order(10)
    @DisplayName("PATCH: 只改标量字段, 关系与未提交字段都不动")
    void patchKeepsEverythingElse() throws Exception {
        String pk = createClazz("10", "\"nickName\":\"旧\",\"adviser\":{\"name\":\"" + P + "-10-T\"},"
                + "\"students\":[{\"name\":\"" + P + "-10-S1\"}]");
        String adviserPk = jdbcTemplate.queryForObject("select adviser_pk from test_clazz where pk = ?", String.class, pk);

        assertEquals(200, call("PATCH", "/class/" + pk, "{\"nickName\":\"新\"}").status);

        assertEquals("新", jdbcTemplate.queryForObject("select nick_name from test_clazz where pk = ?", String.class, pk));
        assertEquals(P + "-10", jdbcTemplate.queryForObject("select name from test_clazz where pk = ?", String.class, pk));
        assertEquals(adviserPk, jdbcTemplate.queryForObject("select adviser_pk from test_clazz where pk = ?", String.class, pk));
        assertEquals(1, countStudents(pk), "PATCH 没提 students, 关系不应变化");
    }

    @Test
    @Order(11)
    @DisplayName("PATCH: 一对多列表按差集保存(改字段 / 新增挂父 / 缺席摘外键 / 只带pk不写库)")
    void patchOneToManyDiff() throws Exception {
        String pk = createClazz("11", "\"students\":[{\"name\":\"" + P + "-11-S1\"},{\"name\":\"" + P + "-11-S2\"}]");
        Resp before = call("GET", "/class/" + pk + "?relations=students", null);
        String s1 = null;
        String s2 = null;
        for (JsonNode node : before.json.get("data").get("students")) {
            if (node.get("name").asText().endsWith("S1")) {
                s1 = node.get("pk").asText();
            } else {
                s2 = node.get("pk").asText();
            }
        }
        assertNotNull(s1);
        assertNotNull(s2);

        // 传 s1(改名) + 新对象; s2 缺席 -> 摘外键; s1 有字段 -> 增量保存
        String body = "{\"students\":[{\"pk\":\"" + s1 + "\",\"name\":\"" + P + "-11-S1-改\"},{\"name\":\"" + P + "-11-S3\"}]}";
        assertEquals(200, call("PATCH", "/class/" + pk, body).status);

        assertEquals(P + "-11-S1-改", jdbcTemplate.queryForObject("select name from test_student where pk = ?", String.class, s1));
        assertNull(jdbcTemplate.queryForObject("select clazz_pk from test_student where pk = ?", String.class, s2),
                "缺席的子对象应被摘掉外键, 但行还在");
        assertEquals(2, countStudents(pk));

        // 只带 pk 的已属父对象: 一个字节都不写(updated 不变)
        Object s1Updated = jdbcTemplate.queryForObject("select updated from test_student where pk = ?", Object.class, s1);
        String plainPkBody = "{\"students\":[{\"pk\":\"" + s1 + "\"},{\"pk\":\""
                + jdbcTemplate.queryForObject("select pk from test_student where clazz_pk = ? and pk <> ?", String.class, pk, s1)
                + "\"}]}";
        assertEquals(200, call("PATCH", "/class/" + pk, plainPkBody).status);
        assertEquals(2, countStudents(pk));
        assertEquals(String.valueOf(s1Updated), String.valueOf(
                        jdbcTemplate.queryForObject("select updated from test_student where pk = ?", Object.class, s1)),
                "只带 pk 的已属父对象不应触发写库");
    }

    @Test
    @Order(12)
    @DisplayName("PATCH: 主键不存在时报 100014")
    void patchMissingPk() throws Exception {
        Resp res = call("PATCH", "/class/" + UUID.randomUUID(), "{\"nickName\":\"" + P + "-12\"}");
        assertEquals(100014, bizCode(res), res.json.toString());
    }

    // ---------------------------------------------------------------- 定点挂载 / 解除

    @Test
    @Order(13)
    @DisplayName("挂载一对多: POST /{pk}/{relation} 返回挂载条数并写入外键")
    void addOneToManyRelation() throws Exception {
        String pk = createClazz("13", null);
        Resp added = call("POST", "/class/" + pk + "/students", "{\"name\":\"" + P + "-13-S\"}");
        assertEquals(200, added.status, added.json.toString());
        assertEquals(1, added.json.get("data").asInt());
        assertEquals(1, countStudents(pk));
    }

    @Test
    @Order(14)
    @DisplayName("一对一(外键在子表): 挂载创建附表行, 解除只摘外键")
    void oneToOneChildHoldsKey() throws Exception {
        String pk = createClazz("14", null);
        Resp added = call("POST", "/class/" + pk + "/info", "{\"introduction\":\"" + P + "-INTRO-14\"}");
        assertEquals(200, added.status, added.json.toString());

        Resp got = call("GET", "/class/" + pk + "?relations=info", null);
        assertEquals(P + "-INTRO-14", got.json.get("data").get("info").get("introduction").asText());

        String infoPk = jdbcTemplate.queryForObject(
                "select pk from test_clazz_info where clazz_pk = ?", String.class, pk);
        assertEquals(200, call("DELETE", "/class/" + pk + "/info/" + infoPk, null).status);

        assertNull(jdbcTemplate.queryForObject("select clazz_pk from test_clazz_info where pk = ?", String.class, infoPk));
        Resp after = call("GET", "/class/" + pk + "?relations=info", null);
        JsonNode info = after.json.get("data").get("info");
        assertTrue(info == null || info.isNull() || info.isEmpty());

        // 重复挂载同一层一对一: 复用已有行做替换, 不能因为附表唯一键冲突报 500
        assertEquals(200, call("POST", "/class/" + pk + "/info", "{\"introduction\":\"" + P + "-INTRO-14-二次\"}").status);
        assertEquals(200, call("POST", "/class/" + pk + "/info", "{\"introduction\":\"" + P + "-INTRO-14-三次\"}").status);
        assertEquals(1, jdbcTemplate.queryForObject(
                "select count(*) from test_clazz_info where clazz_pk = ?", Integer.class, pk));
        Resp replaced = call("GET", "/class/" + pk + "?relations=info", null);
        assertEquals(P + "-INTRO-14-三次", replaced.json.get("data").get("info").get("introduction").asText());

        // PUT 也一样: 带一个没有 pk 的 info 对象, 应当替换现有行而不是插出第二行
        assertEquals(200, call("PUT", "/class",
                "{\"pk\":\"" + pk + "\",\"name\":\"" + P + "-14\",\"info\":{\"introduction\":\"" + P + "-INTRO-14-PUT\"}}").status);
        assertEquals(1, jdbcTemplate.queryForObject(
                "select count(*) from test_clazz_info where clazz_pk = ?", Integer.class, pk));
        Resp put = call("GET", "/class/" + pk + "?relations=info", null);
        assertEquals(P + "-INTRO-14-PUT", put.json.get("data").get("info").get("introduction").asText());
    }

    @Test
    @Order(15)
    @DisplayName("一对一(外键在主表): 重复挂载会替换目标, 解除时 targetPk 不匹配不生效")
    void oneToOneMainHoldsKey() throws Exception {
        String pk = createClazz("15", null);
        assertEquals(200, call("POST", "/class/" + pk + "/adviser", "{\"name\":\"" + P + "-15-A1\"}").status);
        String first = jdbcTemplate.queryForObject("select adviser_pk from test_clazz where pk = ?", String.class, pk);

        assertEquals(200, call("POST", "/class/" + pk + "/adviser", "{\"name\":\"" + P + "-15-A2\"}").status);
        String second = jdbcTemplate.queryForObject("select adviser_pk from test_clazz where pk = ?", String.class, pk);
        assertNotEquals(first, second);
        assertNotNull(jdbcTemplate.queryForObject("select pk from test_teacher where pk = ?", String.class, first),
                "被替换的教师实体不应删除");

        assertEquals(200, call("DELETE", "/class/" + pk + "/adviser/" + first, null).status);
        assertEquals(second, jdbcTemplate.queryForObject("select adviser_pk from test_clazz where pk = ?", String.class, pk),
                "targetPk 与当前外键不一致时不应解除");

        assertEquals(200, call("DELETE", "/class/" + pk + "/adviser/" + second, null).status);
        assertNull(jdbcTemplate.queryForObject("select adviser_pk from test_clazz where pk = ?", String.class, pk));
    }

    @Test
    @Order(16)
    @DisplayName("多对多: 带关系描述数据挂载, 重复挂载只更新描述不新增关系行")
    void attachManyToManyWithRelationData() throws Exception {
        String clazzPk = createClazz("16", null);
        String teacherPk = createTeacher("16-T");

        Resp first = call("POST", "/teacher/" + teacherPk + "/classes",
                "[{\"pk\":\"" + clazzPk + "\",\"course\":{\"name\":\"数学\",\"count\":2}}]");
        assertEquals(200, first.status, first.json.toString());
        assertEquals(1, countRelation(teacherPk, clazzPk));

        Resp got = call("GET", "/teacher/" + teacherPk + "?relations=classes", null);
        assertEquals("数学", courseOf(got.json.get("data"), clazzPk).get("name").asText());

        Resp again = call("POST", "/teacher/" + teacherPk + "/classes",
                "[{\"pk\":\"" + clazzPk + "\",\"course\":{\"name\":\"物理\"}}]");
        assertEquals(200, again.status, again.json.toString());
        assertEquals(1, countRelation(teacherPk, clazzPk), "重复挂载不应产生第二条关系行");

        Resp after = call("GET", "/teacher/" + teacherPk + "?relations=classes", null);
        JsonNode course = courseOf(after.json.get("data"), clazzPk);
        assertEquals("物理", course.get("name").asText());
        assertEquals(2, course.get("count").asInt(), "描述数据按字段增量更新, 没传的字段保留");

        // 反向也要读得到
        Resp fromClazz = call("GET", "/class/" + clazzPk + "?relations=teachers", null);
        assertTrue(pks(fromClazz.json.get("data"), "teachers").contains(teacherPk));
    }

    @Test
    @Order(17)
    @DisplayName("多对多: 解除幂等, 重复解除返回 0 条")
    void removeManyToManyIsIdempotent() throws Exception {
        String clazzPk = createClazz("17", null);
        String teacherPk = createTeacher("17-T");
        assertEquals(200, call("POST", "/teacher/" + teacherPk + "/classes", "{\"pk\":\"" + clazzPk + "\"}").status);

        Resp first = call("DELETE", "/teacher/" + teacherPk + "/classes/" + clazzPk, null);
        assertEquals(200, first.status);
        assertEquals(1, first.json.get("data").asInt());
        assertEquals(0, countRelation(teacherPk, clazzPk));

        Resp second = call("DELETE", "/teacher/" + teacherPk + "/classes/" + clazzPk, null);
        assertEquals(200, second.status);
        assertEquals(0, second.json.get("data").asInt());
    }

    @Test
    @Order(18)
    @DisplayName("关系描述数据: 没有这条关系时更新报 100015")
    void updateRelationDataWithoutRelation() throws Exception {
        String clazzPk = createClazz("18", null);
        String teacherPk = createTeacher("18-T");
        Resp res = call("PATCH", "/teacher/" + teacherPk + "/classes/" + clazzPk, "{\"name\":\"数学\"}");
        assertEquals(100015, bizCode(res), res.json.toString());
    }

    @Test
    @Order(19)
    @DisplayName("不可写关系 / 关系名拼错报 100015, 主实体不存在报 100014")
    void illegalRelationOperations() throws Exception {
        String pk = createClazz("19", null);
        assertEquals(100015, bizCode(call("POST", "/class/" + pk + "/course", "{}")));
        assertEquals(100015, bizCode(call("POST", "/class/" + pk + "/nosuch", "{}")));
        assertEquals(100014, bizCode(call("POST", "/class/" + UUID.randomUUID() + "/students", "{\"name\":\"" + P + "-19-S\"}")));
    }

    // ---------------------------------------------------------------- 删除

    @Test
    @Order(20)
    @DisplayName("删除: 按 pk 删掉后单条查询报 100017")
    void deleteByPk() throws Exception {
        String pk = createClazz("20", null);
        assertEquals(200, call("DELETE", "/class/" + pk, null).status);
        Resp got = call("GET", "/class/" + pk, null);
        assertTrue(got.status != 200 || bizCode(got) == 100017, "删除后应查不到: " + got.json);
    }

    @Test
    @Order(21)
    @DisplayName("删除: 条件删除只删命中行")
    void deleteByCondition() throws Exception {
        String keep = createClazz("21-保留", null);
        String drop = createClazz("21-删除", null);
        Resp deleted = call("DELETE", "/class?conditionRaw=" + enc("name = '" + P + "-21-删除'"), null);
        assertEquals(200, deleted.status, deleted.json.toString());
        assertEquals(1, deleted.json.get("data").asInt());
        assertNotNull(jdbcTemplate.queryForObject("select pk from test_clazz where pk = ?", String.class, keep));
        assertEquals(0, jdbcTemplate.queryForObject("select count(*) from test_clazz where pk = ?", Integer.class, drop));
    }

    // ---------------------------------------------------------------- 工具

    private String createClazz(String suffix, String extraJson) throws Exception {
        String body = "{\"name\":\"" + P + "-" + suffix + "\"" + (extraJson == null ? "" : "," + extraJson) + "}";
        Resp res = call("POST", "/class", body);
        assertEquals(200, res.status, res.json.toString());
        return res.json.get("data").get("pk").asText();
    }

    private String createTeacher(String suffix) throws Exception {
        Resp res = call("POST", "/teacher", "{\"name\":\"" + P + "-" + suffix + "\"}");
        assertEquals(200, res.status, res.json.toString());
        return res.json.get("data").get("pk").asText();
    }

    private int countStudents(String clazzPk) {
        return jdbcTemplate.queryForObject("select count(*) from test_student where clazz_pk = ?", Integer.class, clazzPk);
    }

    private int countRelation(String teacherPk, String clazzPk) {
        return jdbcTemplate.queryForObject("select count(*) from r_test_teacher_t_test_clazz where teacher_pk = ? and clazz_pk = ?",
                Integer.class, teacherPk, clazzPk);
    }

    private static int bizCode(Resp res) {
        JsonNode exception = res.json.get("exception");
        return exception == null ? 0 : exception.get("code").asInt();
    }

    private static JsonNode courseOf(JsonNode teacher, String clazzPk) {
        JsonNode classes = teacher.get("classes");
        assertNotNull(classes, "classes 关系应能读回");
        for (JsonNode node : classes) {
            if (clazzPk.equals(node.get("pk").asText())) {
                JsonNode course = node.get("course");
                assertNotNull(course, "关系描述数据应随关系带出");
                return course;
            }
        }
        throw new AssertionError("关系目标未读到: " + clazzPk);
    }

    private static List<String> pks(JsonNode entity, String field) {
        List<String> result = new ArrayList<>();
        JsonNode array = entity == null ? null : entity.get(field);
        if (array != null && array.isArray()) {
            array.forEach(node -> result.add(node.get("pk").asText()));
        }
        return result;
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
        String body = response.body();
        assertFalse(body == null || body.isEmpty(), method + " " + pathAndQuery + " 响应为空");
        return new Resp(response.statusCode(), objectMapper.readTree(body));
    }
}