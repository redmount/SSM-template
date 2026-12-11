package com.redmount.template.core;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.mybatisflex.annotation.Column;
import com.mybatisflex.annotation.Id;
import com.mybatisflex.annotation.KeyType;
import com.redmount.template.core.annotation.RelationalEntity;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

import java.io.Serial;
import java.io.Serializable;
import java.util.Date;
import java.util.List;

/**
 * 所有实体的基类: 五个框架托管的字段 + 一套统一的主键相等语义.
 *
 * <h2>为什么只有一个基类</h2>
 * 项目里所有表都有 {@code deleted} 列, 所有 DO 都走逻辑删除, 所以原来那个
 * "BaseDO + BaseDOLogicDeletion" 的两层结构已经没有第二种情况可区分了 ——
 * 留着一个只做字段转发的中间类, 只会让每个新实体都要多问一句"我该继承哪个".
 * 现在合并成一个 {@code BaseDO}: 建实体只有一种选择, 不存在选错的可能.
 *
 * <h2>它提供什么</h2>
 * <table border="1">
 *     <caption>托管字段</caption>
 *     <tr><th>字段</th><th>列</th><th>谁维护</th><th>是否输出</th></tr>
 *     <tr><td>{@code pk}</td><td>pk</td><td>业务侧生成(UUID)</td><td>是</td></tr>
 *     <tr><td>{@code created}</td><td>created</td><td>框架写入时填充</td><td>否({@code @JsonIgnore})</td></tr>
 *     <tr><td>{@code updated}</td><td>updated</td><td>框架写入时填充</td><td>否({@code @JsonIgnore})</td></tr>
 *     <tr><td>{@code deleted}</td><td>deleted</td><td>MyBatis-Flex 逻辑删除</td><td>否({@code @JsonIgnore})</td></tr>
 *     <tr><td>{@code present}</td><td>不落库</td><td>框架按本次装载的列填充</td><td>是({@code _present})</td></tr>
 * </table>
 *
 * <h2>逻辑删除是自动的</h2>
 * {@code deleted} 上的 {@code @Column(isLogicDelete = true)} 让 MyBatis-Flex 接管三件事:
 * <ul>
 *     <li>{@code select*} 自动追加 {@code deleted = 0}</li>
 *     <li>{@code deleteById} / {@code deleteByQuery} 自动改写为 {@code update ... set deleted = 1}</li>
 *     <li>{@code update*} 自动追加 {@code deleted = 0}, 防止更新到已删除的行</li>
 * </ul>
 * 但手写的注解 SQL(如 {@code Mapper.updateColumns} / {@code clearReference}) 不受框架接管,
 * 必须自己带上 {@code deleted = 0}.
 *
 * <h2>使用样例</h2>
 * <pre>{@code
 * // 1. 建表 DO: 继承它, 只写自己表的业务列
 * @Table("test_clazz")
 * @RelationalEntity
 * @Data
 * @EqualsAndHashCode(callSuper = true, onlyExplicitlyIncluded = true)
 * public class TestClazz extends BaseDO {
 *     private String name;
 * }
 *
 * // 2. Model 再继承 DO, 不加任何字段也能用
 * // 3. 相等性: 主键相同即同一个实体, 与其余字段无关
 * new ClazzModel("c01").equals(new ClazzModel("c01")); // true
 * }</pre>
 *
 * <h2>相等性为什么按主键</h2>
 * 实体是"有身份的", 不是"值对象". 同一个班从两个接口查出来, 字段可能一个带 {@code students}
 * 一个不带, 但它们仍是同一个班; 反过来, 两个字段完全相同但主键不同的行是两个班.
 * 这套语义只在基类写一次: 子类统一用
 * {@code @EqualsAndHashCode(callSuper = true, onlyExplicitlyIncluded = true)} 转调本类,
 * 不再把各自字段拉进来比较.
 *
 * @author 朱峰
 * @date 2018年11月19日
 */
@RelationalEntity
@Getter
@Setter
@ToString
public class BaseDO implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 主键.
     * <p>
     * 由业务侧生成(UUID), 所以 {@code keyType} 固定为 {@code None}:
     * 交给 MyBatis-Flex 原样写入, 不让它去做自增或回填.
     */
    @Id(keyType = KeyType.None)
    @Schema(description = "主键")
    private String pk;

    /**
     * 数据创建时间, 只用于持久化, 不参与 JSON 输出.
     */
    @Schema(description = "数据创建时间")
    @JsonIgnore
    private Date created;

    /**
     * 数据最后一次更新时间, 只用于持久化, 不参与 JSON 输出.
     */
    @Schema(description = "数据最后一次更新时间")
    @JsonIgnore
    private Date updated;

    /**
     * 逻辑删除标记: 0 未删除, 1 已删除.
     * <p>
     * {@code isLogicDelete = true} 让 MyBatis-Flex 把这列当成墓碑列:
     * 查询自动过滤, 删除自动改写成更新, 更新自动加过滤条件.
     * <p>
     * 默认值为 {@code false}: 新建实体还没落库就已经是"未删除"状态, 不会因为忘了赋值而查不出来.
     */
    @Column(isLogicDelete = true)
    @JsonIgnore
    private Boolean deleted = false;

    /**
     * 本次查询实际装载了哪些属性(列).
     * <p>
     * 只用于接口输出: 前端据此区分"查出来了但值是 null"和"这个属性压根没查",
     * 回写(PATCH)时就不会把"没查"误当成"要清空"。
     * <p>
     * {@code ignore = true} 保证它不参与任何 INSERT/UPDATE, 也不出现在自动生成的列里。
     */
    @Column(ignore = true)
    @JsonProperty("_present")
    @Schema(description = "本次查询实际装载的属性(列)名")
    private List<String> present;

    /**
     * 按主键判断相等.
     * <p>
     * 主键为空时只认同一个对象(未持久化的两个空主键实体不相等),
     * 避免"两个刚 new 出来的对象互相 equals"这种经典坑。
     *
     * @param o 另一个对象
     * @return 主键相同则为 true
     */
    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof BaseDO other)) {
            return false;
        }
        return pk != null && pk.equals(other.pk);
    }

    @Override
    public int hashCode() {
        return pk == null ? 0 : pk.hashCode();
    }
}