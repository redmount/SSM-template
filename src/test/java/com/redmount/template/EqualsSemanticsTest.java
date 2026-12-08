package com.redmount.template;

import com.redmount.template.base.model.TestStudent;
import com.redmount.template.model.StudentModel;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 实体相等性语义的守护测试
 * <p>
 * 规则只有一条: 主键相同即同一个实体。
 * 谁要是把某个实体的 {@code @EqualsAndHashCode(callSuper = true, onlyExplicitlyIncluded = true)}
 * 改回 {@code @Data} 的默认行为, 这里立刻会红。
 *
 * @author 朱峰
 * @date 2026年12月8日
 */
class EqualsSemanticsTest {

    private StudentModel student(String pk, String name) {
        StudentModel model = new StudentModel();
        model.setPk(pk);
        model.setName(name);
        return model;
    }

    @Test
    @DisplayName("主键相同即相等, 与其它字段无关")
    void samePkEqualsWhateverTheOtherFields() {
        StudentModel a = student("s001", "张三");
        StudentModel b = student("s001", "李四");
        assertTrue(a.equals(b));
        assertEquals(a.hashCode(), b.hashCode());
    }

    @Test
    @DisplayName("主键不同则不等, 即使名字一样")
    void differentPkNotEqualsEvenWithSameName() {
        StudentModel a = student("s001", "张三");
        StudentModel b = student("s002", "张三");
        assertFalse(a.equals(b));
    }

    @Test
    @DisplayName("两个未持久化实体(主键都为空)互不相等")
    void twoTransientEntitiesAreNotEqual() {
        StudentModel a = student(null, "张三");
        StudentModel b = student(null, "张三");
        assertNotEquals(a, b);
        // 但自己和自己必须相等
        assertTrue(a.equals(a));
    }

    @Test
    @DisplayName("跨类型即使主键相同也不相等")
    void differentTypesNotEqual() {
        StudentModel model = student("s001", "张三");
        TestStudent doOnly = new TestStudent();
        doOnly.setPk("s001");
        doOnly.setName("张三");
        assertFalse(model.equals(doOnly));
    }

    @Test
    @DisplayName("集合按主键去重")
    void listContainsDeduplicatesByPk() {
        List<StudentModel> list = new ArrayList<>();
        list.add(student("s001", "张三"));
        assertTrue(list.contains(student("s001", "改了名也还是同一个")));
        assertFalse(list.contains(student("s002", "张三")));
    }

    @Test
    @DisplayName("created / updated 变动不影响相等性")
    void timestampChangesDoNotMatter() {
        StudentModel a = student("s001", "张三");
        StudentModel b = student("s001", "张三");
        a.setUpdated(new java.util.Date(0L));
        b.setUpdated(new java.util.Date(1000L));
        assertEquals(a, b);
    }
}