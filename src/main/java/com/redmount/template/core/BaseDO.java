package com.redmount.template.core;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.mybatisflex.annotation.Column;
import com.mybatisflex.annotation.Id;
import com.mybatisflex.annotation.KeyType;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

import java.io.Serializable;
import java.util.Date;
import java.util.List;

/**
 * 所有实体的基类
 * <ul>
 *     <li>pk 由业务侧生成(UUID)，因此 keyType 固定为 None，交由 MyBatis-Flex 原样写入</li>
 *     <li>created / updated 只用于持久化，不参与 JSON 输出(替代原先 FastJson 的全局字段过滤器)</li>
 * </ul>
 * <p>
 * 相等性语义: <b>主键相同即同一个实体</b>。
 * equals / hashCode 在这里手写, 子类统一用 {@code @RelationedEntity} 标注,
 * 只会转调本类实现, 不再把各自字段拉进来比较。
 *
 * @author 朱峰
 * @date 2018年11月19日
 */
@Getter
@Setter
@ToString
public class BaseDO implements Serializable {
    private static final long serialVersionUID = 1L;

    @Id(keyType = KeyType.None)
    @Schema(description = "主键")
    private String pk;

    @Schema(description = "数据创建时间")
    @JsonIgnore
    private Date created;

    @Schema(description = "数据最后一次更新时间")
    @JsonIgnore
    private Date updated;

    /**
     * 本次查询实际装载了哪些属性(列)。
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
     * 按主键判断相等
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