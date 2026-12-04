package com.redmount.template.core.query;

import com.redmount.template.core.exception.ServiceException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 条件解析的单元测试.
 * <p>
 * 这一层不碰数据库, 是"条件查询不被拼成任意 SQL"的第一道闸门, 必须有回归测试.
 */
class ConditionParserTest {

    @Test
    @DisplayName("普通等值条件")
    void parseEquals() {
        List<ConditionAtom> atoms = ConditionParser.parse("name = '一班'");
        assertEquals(1, atoms.size());
        assertEquals("name", atoms.get(0).getScalarProperty());
        assertEquals(ConditionAtom.Operator.EQ, atoms.get(0).getOperator());
        assertEquals("一班", atoms.get(0).getSingleValue());
        assertTrue(!atoms.get(0).isRelationPath());
    }

    @Test
    @DisplayName("关系路径条件 adviser.name like")
    void parseRelationPath() {
        List<ConditionAtom> atoms = ConditionParser.parse("adviser.name like '李%'");
        assertEquals(1, atoms.size());
        assertEquals(List.of("adviser", "name"), atoms.get(0).getPath());
        assertEquals("name", atoms.get(0).getScalarProperty());
        assertEquals(List.of("adviser"), atoms.get(0).getRelationSegments());
        assertEquals(ConditionAtom.Operator.LIKE, atoms.get(0).getOperator());
    }

    @Test
    @DisplayName("and 连接多个条件")
    void parseAndConditions() {
        List<ConditionAtom> atoms = ConditionParser.parse("name = '一班' and nickName != 'x'");
        assertEquals(2, atoms.size());
        assertEquals(ConditionAtom.Operator.NE, atoms.get(1).getOperator());
    }

    @Test
    @DisplayName("in 列表")
    void parseInList() {
        List<ConditionAtom> atoms = ConditionParser.parse("name in ('一班','二班')");
        assertEquals(1, atoms.size());
        assertEquals(ConditionAtom.Operator.IN, atoms.get(0).getOperator());
        assertEquals(List.of("一班", "二班"), atoms.get(0).getValues());
    }

    @Test
    @DisplayName("负向运算符转正向用于查关联表")
    void negativeOperatorToPositive() {
        ConditionAtom atom = ConditionParser.parse("teachers.name != '张三'").get(0);
        assertTrue(atom.isNegative());
        assertEquals(ConditionAtom.Operator.EQ, atom.toPositiveOperator());
    }

    @Test
    @DisplayName("or 必须被拒绝")
    void rejectOr() {
        assertThrows(ServiceException.class, () -> ConditionParser.parse("name = 'a' or 1 = 1"));
    }

    @Test
    @DisplayName("分号/注释必须被拒绝")
    void rejectInjectionChars() {
        assertThrows(ServiceException.class, () -> ConditionParser.parse("name = 'a'; drop table test_clazz"));
        assertThrows(ServiceException.class, () -> ConditionParser.parse("name = 'a' -- x"));
        assertThrows(ServiceException.class, () -> ConditionParser.parse("name = 'a' /* x */"));
    }

    @Test
    @DisplayName("单引号不闭合必须被拒绝")
    void rejectUnbalancedQuote() {
        assertThrows(ServiceException.class, () -> ConditionParser.parse("name = 'a"));
    }

    @Test
    @DisplayName("括号与函数必须被拒绝")
    void rejectFunction() {
        assertThrows(ServiceException.class, () -> ConditionParser.parse("length(name) > 1"));
    }

    @Test
    @DisplayName("空条件解析为空列表")
    void parseBlank() {
        assertTrue(ConditionParser.parse(null).isEmpty());
        assertTrue(ConditionParser.parse("   ").isEmpty());
    }
}