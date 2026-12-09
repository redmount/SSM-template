package com.redmount.template;

import com.mybatisflex.core.query.QueryWrapper;
import com.redmount.template.base.model.TestClazz;
import com.redmount.template.base.model.TestStudent;
import com.redmount.template.core.Mapper;
import com.redmount.template.service.ClazzService;
import com.redmount.template.service.StudentService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * service 公开 mapper 的守护测试
 * <p>
 * 验证 {@code getMapper()} 返回的是"本表"的 mapper, 而不是别的东西;
 * 并且拿到的 mapper 能直接执行查询, 调用方不需要再经过 service 的封装方法。
 *
 * @author 朱峰
 * @date 2026年12月10日
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class MapperExposureTest {

    @Autowired
    private ClazzService clazzService;

    @Autowired
    private StudentService studentService;

    @Test
    @DisplayName("getMapper 返回可用的单表 mapper, getBaseDOClass 返回对应的 DO")
    void mapperIsUsable() {
        Mapper<?> mapper = clazzService.getMapper();
        assertNotNull(mapper);
        assertSame(TestClazz.class, clazzService.getBaseDOClass());

        long count = mapper.selectCountByQuery(QueryWrapper.create());
        assertEquals(12L, count);
    }

    @Test
    @DisplayName("不同 service 拿到的是各自的 mapper, 不会串表")
    void eachServiceOwnsItsMapper() {
        assertSame(TestStudent.class, studentService.getBaseDOClass());

        long students = studentService.getMapper().selectCountByQuery(QueryWrapper.create());
        long clazzes = clazzService.getMapper().selectCountByQuery(QueryWrapper.create());

        assertEquals(480L, students);
        assertEquals(12L, clazzes);
    }
}