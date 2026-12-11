package com.redmount.template.core;

import com.mybatisflex.core.BaseMapper;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;
import java.util.Map;

/**
 * 定制版 MyBatis Mapper 插件接口，如需其他接口参考官方文档自行添加。
 * <p>
 * MyBatis-Flex 的 BaseMapper 已内置单表 CRUD、条件构造、分页等能力，
 * 不再需要 tk.mybatis 的 BaseMapper/ConditionMapper/IdsMapper/InsertListMapper 组合。
 *
 * @author 朱峰
 * @date 2018年11月12日
 */
public interface Mapper<T> extends BaseMapper<T> {

    /**
     * 把外键列清成 SQL NULL
     * <p>
     * 专门用于"解除一对多关系": 子表里指向父实体的外键必须写成 NULL 而不是空串,
     * 否则 {@code is null} 查不到、JOIN 不上, 会留下孤儿行。
     * <p>
     * 为什么不用 {@code updateByQuery(entity, ignoreNulls, ...)}:
     * {@code ignoreNulls = true} 会把要清空的这一列一起跳过, 拼出空 SET 的非法 SQL;
     * 改成 {@code false} 又会把实体里所有 null 字段一并写入, 整行数据被清掉。
     * <p>
     * 表名与列名只来自实体的 {@code @Table} / 关系注解, 不接受外部输入, 不存在注入面。
     *
     * @param tableName     表名
     * @param foreignColumn 外键列名(下划线)
     * @param parentPk      父实体主键
     * @return 受影响的行数
     */
    @Update("update `${tableName}` set `${foreignColumn}` = null where `${foreignColumn}` = #{parentPk} and `deleted` = 0")
    int clearReference(@Param("tableName") String tableName,
                       @Param("foreignColumn") String foreignColumn,
                       @Param("parentPk") String parentPk);

    /**
     * 一条 SQL 插入多行
     * <p>
     * MySQL 的多值 {@code INSERT} 只有一份列清单, 所以行与行之间必须"列对齐":
     * 调用方按各自取了哪些列分组, 同一组的列一致才拼进来。没出现在列清单里的列
     * 落数据库默认值 —— 与 {@code BaseMapper.insert} 忽略 null 字段的行为一致。
     * <p>
     * 不走框架的批量通道: {@code Db.executeBatch}、{@code Db.updateEntitiesBatch}
     * 这类方法是另一条 SqlSession, 与 Spring 事务不共享, 事务内看不到彼此的效果。
     * 这里只是一条普通 INSERT 语句, 和其它语句在同一个事务里。
     *
     * @param tableName 表名
     * @param columns   列名(下划线), 各行共享
     * @param rows      每行的值, 顺序与 {@code columns} 一一对应
     * @return 受影响的行数
     */
    @Insert({"<script>",
            "insert into `${tableName}` (",
            "<foreach collection='columns' item='columnName' separator=','>`${columnName}`</foreach>",
            ") values ",
            "<foreach collection='rows' item='row' separator=','>",
            "(",
            "<foreach collection='row' item='value' separator=','>#{value,jdbcType=NULL}</foreach>",
            ")",
            "</foreach>",
            "</script>"})
    int insertBatchRows(@Param("tableName") String tableName,
                        @Param("columns") List<String> columns,
                        @Param("rows") List<List<Object>> rows);

    /**
     * 批量把外键列清成 SQL NULL
     * <p>
     * 删除父实体前用它解开"一堆父实体名下的一堆子实体", 一条语句搞定,
     * 不用按父实体逐个 UPDATE。分批大小由调用方控制。
     *
     * @param tableName     表名
     * @param foreignColumn 外键列名(下划线)
     * @param parentPks     父实体主键列表, 不能为空
     * @return 受影响的行数
     */
    @Update({"<script>",
            "update `${tableName}` set `${foreignColumn}` = null ",
            "where `${foreignColumn}` in ",
            "<foreach collection='parentPks' item='parentPk' open='(' separator=',' close=')'>#{parentPk}</foreach>",
            " and `deleted` = 0",
            "</script>"})
    int clearReferenceBatch(@Param("tableName") String tableName,
                            @Param("foreignColumn") String foreignColumn,
                            @Param("parentPks") List<String> parentPks);

    /**
     * 把外键列清成 SQL NULL, 但保留指定的一批子实体不动
     * <p>
     * 与 {@link #clearReference} 的区别只在最后那个 {@code not in}: 重挂关系时,
     * 列表里已经挂在名下的子项不需要"先解除再挂回", 一条 UPDATE 就能把差额解绑掉,
     * 省掉每个子项一次无谓的外键重写。
     * <p>
     * {@code keepPks} 为空时退化成全量清空, 与 {@link #clearReference} 等价。
     * 表名与列名只来自实体注解, 主键值走 {@code #{}} 预编译, 不存在注入面。
     *
     * @param tableName     表名
     * @param foreignColumn 外键列名(下划线)
     * @param parentPk      父实体主键
     * @param keepPks       需要保留的子实体主键, 允许为空
     * @return 受影响的行数
     */
    @Update({"<script>",
            "update `${tableName}` set `${foreignColumn}` = null ",
            "where `${foreignColumn}` = #{parentPk} and `deleted` = 0",
            "<if test='keepPks != null and keepPks.size() > 0'>",
            " and `pk` not in ",
            "<foreach collection='keepPks' item='keepPk' open='(' separator=',' close=')'>#{keepPk}</foreach>",
            "</if>",
            "</script>"})
    int clearReferenceExcept(@Param("tableName") String tableName,
                             @Param("foreignColumn") String foreignColumn,
                             @Param("parentPk") String parentPk,
                             @Param("keepPks") List<String> keepPks);

    /**
     * 查出当前挂在这个父实体名下的子实体主键
     * <p>
     * 重挂关系时用来回答"这个子项本来就在我名下吗": 已经在的就不必再写外键,
     * 不在的(包括属于别的父实体的)才需要改归属。
     *
     * @param tableName     表名
     * @param foreignColumn 外键列名(下划线)
     * @param parentPk      父实体主键
     * @return 子实体主键列表
     */
    @Select("select `pk` from `${tableName}` where `${foreignColumn}` = #{parentPk} and `deleted` = 0")
    List<String> selectReferencePks(@Param("tableName") String tableName,
                                    @Param("foreignColumn") String foreignColumn,
                                    @Param("parentPk") String parentPk);

    /**
     * 物理删除多对多关系表里指向某些父实体的关系行
     * <p>
     * 中间表存的是"两个实体之间有没有关系", 不是业务数据, 没有"软删除后还能恢复"的场景,
     * 所以这里走真正的 {@code delete}, 而不是 MyBatis-Flex 的逻辑删除改写:
     * 否则每重挂一次关系就多留一批 {@code deleted = 1} 的历史行, 只增不减.
     * <p>
     * 因此中间表的删除必须走这个方法, <b>不要</b>对它调 {@code deleteById} /
     * {@code deleteByQuery} —— 那两条会被框架改写成打标记, 行还在库里.
     * <p>
     * 表名与列名只来自实体的 {@code @Table} / 关系注解, 不接受外部输入;
     * 主键值走 {@code #{}} 预编译, 不存在注入面.
     *
     * @param tableName      中间表表名
     * @param relationColumn 记录父实体主键的列名(下划线)
     * @param parentPks      父实体主键列表, 不能为空
     * @return 实际删除的行数
     */
    @Delete({"<script>",
            "delete from `${tableName}` where `${relationColumn}` in ",
            "<foreach collection='parentPks' item='parentPk' open='(' separator=',' close=')'>#{parentPk}</foreach>",
            "</script>"})
    int deleteRelationRows(@Param("tableName") String tableName,
                           @Param("relationColumn") String relationColumn,
                           @Param("parentPks") List<String> parentPks);

    /**
     * 按指定列更新一行
     * <p>
     * 更新语义以实体的 {@code _present} 为准, 所以不能再用
     * {@code update(entity, ignoreNulls)} 的两档: 那样只能"全写"或"跳过 null",
     * 没法表达"只写这几列, 而且其中某几列要写成 null".
     * <p>
     * 列名来自实体的表结构映射, {@code updated} 由数据库统一刷新, 不接受外部输入.
     *
     * @param tableName 表名
     * @param items     要写的列, 每项含 {@code column}(下划线列名) 与 {@code value}(允许 null)
     * @param pk        主键
     * @return 受影响的行数
     */
    @Update({"<script>",
            "update `${tableName}` set ",
            "<foreach collection='items' item='it' separator=','>",
            "`${it.column}` = #{it.value,jdbcType=NULL}",
            "</foreach>",
            ", `updated` = now() where `pk` = #{pk} and `deleted` = 0",
            "</script>"})
    int updateColumns(@Param("tableName") String tableName,
                      @Param("items") List<Map<String, Object>> items,
                      @Param("pk") String pk);
}