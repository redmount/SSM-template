package com.redmount.template.core;

import com.mybatisflex.core.BaseMapper;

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
}