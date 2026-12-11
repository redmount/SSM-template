package com.redmount.template;

import com.mybatisflex.core.row.Db;
import com.redmount.template.base.model.TestClazz;
import com.redmount.template.base.repo.TestClazzMapper;
import com.redmount.template.core.Mapper;
import com.redmount.template.model.ClazzModel;
import com.redmount.template.service.ClazzService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * MyBatis-Flex 批量写通道的缺陷复现
 * <p>
 * 老的 {@code ModelService#save(List)} 已于 2026-12-11 整体删除(无人调用且语义与主流程冲突),
 * 本类保留用于记录当时踩到的坑: {@code Db.executeBatch} 这条批量通道不可用。
 * 现在它们与生产代码无关, 只作为技术记录存在, 删掉也不影响功能。
 * <p>
 * 运行方式(项目根目录):
 * <pre>mvn -o test -Dtest=BugReproTest</pre>
 * 三个用例互不依赖, 也可以单独跑。
 *
 * @author 朱峰
 * @date 2026年12月11日
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class BugReproTest {

    @Autowired
    private ClazzService clazzService;

    /**
     * BUG 1: 第二个参数传通用接口 {@code Mapper.class}
     * <p>
     * 预期: 抛 BindingException, 提示 Mapper 没有注册到 MapperRegistry。
     * 这一步不会碰到数据库 —— 语句在解析阶段就失败了。
     */
    @Test
    @DisplayName("BUG1: 传通用 Mapper 接口 -> MapperRegistry 报错")
    void bug1GenericMapperIsNotRegistered() {
        ClazzModel model = new ClazzModel();
        model.setPk("c01");
        model.setDetail("never-written");

        Exception e = assertThrows(Exception.class, () ->
                Db.executeBatch(List.of(model), Mapper.class,
                        (mm, entity) -> mm.update(entity, true)));

        System.out.println(">>> BUG1 异常类型: " + e.getClass().getName());
        System.out.println(">>> BUG1 异常信息: " + rootMessage(e));
    }

    /**
     * BUG 2: 换成具体 Mapper 后不再抛异常, 但更新静默不生效
     * <p>
     * 预期: 打印的 rows 是 1(执行"成功"), 但紧接着查出来的 detail 仍是旧值,
     * 长度 36、内容是"高一(1)班，..." 那段原文。
     * 测试结束随事务回滚, 不会改动库里的数据。
     */
    @Test
    @Transactional
    @DisplayName("BUG2: 具体 Mapper -> 执行成功但写不进去")
    void bug2UpdateSilentlyLost() {
        TestClazz before = (TestClazz) clazzService.getMapper().selectOneById("c01");
        System.out.println(">>> BUG2 更新前 detail 长度: "
                + (before.getDetail() == null ? 0 : before.getDetail().length()));

        ClazzModel model = new ClazzModel();
        model.setPk("c01");
        model.setDetail("bug2-should-be-written");

        int[] rows = Db.executeBatch(List.of(model), TestClazzMapper.class,
                (mm, entity) -> mm.update(entity, true));

        TestClazz after = (TestClazz) clazzService.getMapper().selectOneById("c01");
        String detail = after.getDetail();
        System.out.println(">>> BUG2 批量执行返回 rows: " + rows[0]);
        System.out.println(">>> BUG2 更新后 detail: "
                + (detail == null ? "<NULL>" : detail.length() + " 字符"));

        if ("bug2-should-be-written".equals(detail)) {
            fail("预期复现失败: 这次更新居然生效了, 说明执行器行为变了, 需要重新判断");
        }
    }

    /**
     * 对照组: 同样的实体, 直接调 mapper.update(entity, true) 是能写进去的。
     * <p>
     * 用来证明问题不在实体、不在 Mapper, 而在 Db.executeBatch 这条通道上。
     */
    @Test
    @Transactional
    @DisplayName("对照: 直接 mapper.update 能写入")
    @SuppressWarnings({"unchecked", "rawtypes"})
    void controlDirectMapperUpdate() {
        ClazzModel model = new ClazzModel();
        model.setPk("c01");
        model.setDetail("direct-mapper-update");

        Mapper rawMapper = (Mapper) clazzService.getMapper();
        int rows = rawMapper.update(model, true);

        TestClazz after = (TestClazz) clazzService.getMapper().selectOneById("c01");
        System.out.println(">>> 对照 rows=" + rows + " detail=" + after.getDetail());
    }

    private String rootMessage(Throwable e) {
        Throwable current = e;
        while (current.getCause() != null) {
            current = current.getCause();
        }
        return current.getMessage();
    }
}