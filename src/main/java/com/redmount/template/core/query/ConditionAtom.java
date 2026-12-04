package com.redmount.template.core.query;

import java.util.List;

/**
 * 一个条件原子: 路径 + 运算符 + 值.
 * <p>
 * 路径按 "." 分段, 第一段开始依次是本模型上的关系字段, 最后一段是标量字段.
 * 例如 {@code adviser.name} 表示 "班主任的姓名", {@code nickName} 表示本表的昵称.
 *
 * @author 朱峰
 */
public class ConditionAtom {

    /**
     * 支持的运算符. 负向运算符(不等/不匹配/不在)在多值关系上统一解释为
     * "整体不含", 而不是 "存在一个不满足的关联对象".
     */
    public enum Operator {
        EQ, NE, GT, GE, LT, LE, LIKE, NOT_LIKE, IN, NOT_IN
    }

    private final List<String> path;
    private final Operator operator;
    private final List<String> values;

    public ConditionAtom(List<String> path, Operator operator, List<String> values) {
        this.path = path;
        this.operator = operator;
        this.values = values;
    }

    public List<String> getPath() {
        return path;
    }

    public Operator getOperator() {
        return operator;
    }

    public List<String> getValues() {
        return values;
    }

    public String getSingleValue() {
        return values == null || values.isEmpty() ? null : values.get(0);
    }

    /**
     * @return 路径上是否带关系, 即是否形如 a.b 或 a.b.c
     */
    public boolean isRelationPath() {
        return path != null && path.size() > 1;
    }

    /**
     * @return 路径最后一段, 即真正参与比较的标量字段
     */
    public String getScalarProperty() {
        return path.get(path.size() - 1);
    }

    /**
     * @return 路径中除最后一段之外的关系字段链
     */
    public List<String> getRelationSegments() {
        return path.subList(0, path.size() - 1);
    }

    public boolean isNegative() {
        return operator == Operator.NE || operator == Operator.NOT_LIKE || operator == Operator.NOT_IN;
    }

    /**
     * 取正向等价运算符.
     * <p>
     * 负向条件在实现上是"先查出命中的关联对象, 再对主表做 NOT IN",
     * 所以查关联表时要用正向运算符.
     *
     * @return 正向运算符
     */
    public Operator toPositiveOperator() {
        switch (operator) {
            case NE:
                return Operator.EQ;
            case NOT_LIKE:
                return Operator.LIKE;
            case NOT_IN:
                return Operator.IN;
            default:
                return operator;
        }
    }

    @Override
    public String toString() {
        return String.join(".", path) + " " + operator + " " + values;
    }
}
