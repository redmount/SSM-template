package com.redmount.template.core.security;

import com.redmount.template.core.exception.ServiceException;
import com.redmount.template.model.ClazzModel;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * conditionRaw / orderBy 的恶意字符串防护
 */
class SqlGuardTest {

    @Test
    @DisplayName("正常的 where 片段放行")
    void allowNormalConditions() {
        String[] allowed = {
                "test_clazz.name = '一班'",
                "test_clazz.name like '%班%'",
                "pk in (select clazz_pk from test_student where age > 10)",
                "created > '2026-01-01' and updated is not null",
                "test_clazz.name = 'it''s ok'"
        };
        for (String raw : allowed) {
            assertEquals(raw, SqlGuard.checkRawCondition(raw));
        }
    }

    @Test
    @DisplayName("分号堆叠语句被拦截")
    void rejectStackedStatement() {
        for (String raw : new String[]{
                "1=1; insert into test_clazz(pk) values('x')",
                "1=1;",
                "1=1 #comment",
                "1=1 -- comment",
                "1=1 /* comment */"}) {
            ServiceException e = assertThrows(ServiceException.class, () -> SqlGuard.checkRawCondition(raw));
            assertEquals(100020, e.getException().getCode(), raw);
        }
    }

    @Test
    @DisplayName("常见注入载荷被拦截")
    void rejectInjectionPayload() {
        String[] payloads = {
                "1=1 or sleep(3)",
                "1=1 or benchmark(1000000, md5('a'))",
                "1=1 union select pk from test_student",
                "load_file('/etc/passwd') = ''",
                "1=1 and (select count(*) from information_schema.tables) > 0",
                "@@version like '%'",
                "1=1 into outfile '/tmp/x'",
                "updatexml(1, concat(0x7e, version()), 1) = 1",
                "1=1 or extractvalue(1, concat(0x7e, user())) = 1",
                "1=1 and 'a\\' = 'a"
        };
        for (String raw : payloads) {
            ServiceException e = assertThrows(ServiceException.class, () -> SqlGuard.checkRawCondition(raw), raw);
            assertEquals(100020, e.getException().getCode(), raw);
        }
    }

    @Test
    @DisplayName("单引号不闭合、超长片段被拦截")
    void rejectMalformed() {
        assertThrows(ServiceException.class, () -> SqlGuard.checkRawCondition("name = 'abc"));
        String longRaw = "name = 'a' and " + "1=1 and ".repeat(400) + "1=1";
        assertTrue(longRaw.length() > 2000);
        assertThrows(ServiceException.class, () -> SqlGuard.checkRawCondition(longRaw));
    }

    @Test
    @DisplayName("orderBy 只允许实体字段与 asc/desc")
    void checkOrderBy() {
        assertEquals("updated desc", SqlGuard.checkOrderBy("updated desc", ClazzModel.class));
        assertEquals("name asc,created desc", SqlGuard.checkOrderBy("name asc, created desc", ClazzModel.class));
        assertEquals("name", SqlGuard.checkOrderBy("name", ClazzModel.class));
        // 驼峰转下划线
        assertEquals("adviser_pk asc", SqlGuard.checkOrderBy("adviserPk asc", ClazzModel.class));
        assertNull(SqlGuard.checkOrderBy("  ", ClazzModel.class));
        assertNull(SqlGuard.checkOrderBy(null, ClazzModel.class));
    }

    @Test
    @DisplayName("orderBy 里的表达式、子查询、未知字段被拦截")
    void rejectDangerousOrderBy() {
        String[] bad = {
                "(select sleep(1))",
                "name,(select 1)",
                "name; drop table test_clazz",
                "name desc -- x",
                "case when 1=1 then name else updated end",
                "nosuchfield desc",
                "name'"
        };
        for (String orderBy : bad) {
            ServiceException e = assertThrows(ServiceException.class,
                    () -> SqlGuard.checkOrderBy(orderBy, ClazzModel.class), orderBy);
            assertEquals(100019, e.getException().getCode(), orderBy);
        }
    }
}