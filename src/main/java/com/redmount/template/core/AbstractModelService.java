package com.redmount.template.core;

import com.redmount.template.core.annotation.RelationData;
import com.redmount.template.core.annotation.RelationalEntity;
import com.redmount.template.core.support.SchemaOperations;
import com.redmount.template.core.support.WriteOperations;
import org.apache.ibatis.session.SqlSession;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.ParameterizedType;
import java.util.List;

/**
 * 实体服务的装配基类: 只负责"我是谁"和"谁能进来", 不再承载任何业务逻辑.
 *
 * <h2>它还剩什么</h2>
 * <ul>
 *     <li><b>构造期校验</b>: 从泛型父类取 Model 类型, 校验 {@link RelationData} 与
 *         {@link RelationalEntity} 注解, 缺了就在启动时炸掉, 而不是等到第一个请求</li>
 *     <li><b>基础设施注入</b>: {@link SqlSession} 与 {@link ApplicationContext}</li>
 *     <li><b>能力接口的访问器实现</b>: 把上面这些字段暴露给四个能力接口</li>
 *     <li><b>写方法的事务边界</b>: 十个写方法在这里显式覆写, 只做转发, 事务注解标在类上</li>
 * </ul>
 *
 * <h2>使用样例</h2>
 * <pre>{@code
 * // 业务侧用法一行没变: 仍然只继承这个类
 * @Service
 * public class ClazzServiceImpl extends AbstractModelService<ClazzModel> implements ClazzService {
 *     // 想定制关系装载就覆写 listForRelationLoad
 *     // 想定制查询结果就覆写 afterGetModel
 * }
 * }</pre>
 *
 * <h2>为什么这样拆</h2>
 * <ul>
 *     <li>原来这个类是 2226 行的一个大文件, 五个职责挤在一起, 改任何一处都要重新理解全局.
 *         Java 没有 C# 的 partial class, 所以用"接口 + default 方法"按能力切成四个文件:
 *         {@code RelationOperations} / {@code QueryOperations} / {@code WriteOperations} /
 *         {@code SchemaOperations}, 加上公共底座 {@code ModelServiceSupport}.</li>
 *     <li>切分后每个文件只讲一件事, 且都带示例与设计理由; 对外的
 *         {@link ModelService} 契约一个字没改, Controller 与子类都不用动.</li>
 *     <li><b>事务为什么留在这里</b>: Spring 对"接口 default 方法上的 {@code @Transactional}"
 *         在代理场景下不保证生效, 而写路径必须在一个事务里完成(主表 + 关系). 所以把十个写方法
 *         显式覆写一遍, 注解标在具体类的方法上, 方法体只有一行 {@code super} 转发.
 *         多写十行, 换来事务边界确定不移, 这笔账是划算的.</li>
 *     <li><b>mapper 不再存字段</b>: 原实现把 mapper 赋给实例字段再用, 而 service 是单例,
 *         并发请求会互相覆盖. 现在所有 mapper 都由 {@link #mapper()} 现取成局部变量,
 *         这个隐患随拆分一并消失.</li>
 * </ul>
 *
 * @param <T> 实体 Model 类型
 * @author 朱峰
 */
public abstract class AbstractModelService<T extends BaseDO>
        implements ModelService<T>, WriteOperations<T>, SchemaOperations<T> {

    @Autowired
    private SqlSession sqlSession;

    /**
     * 用于按类型取关系目标实体的 service.
     */
    @Autowired
    private ApplicationContext applicationContext;

    /**
     * 当前泛型真实类型的Class.
     */
    private final Class<T> modelClass;

    /**
     * Model 类上的 {@link RelationData} 注解, 里面带着 DO 类型与 Mapper 类型.
     */
    private final RelationData modelAnnotation;

    /**
     * 本 service 管辖的 DO 类型.
     */
    private final Class<?> modelBaseDOClass;

    /**
     * 从泛型父类解析出 Model 类型, 并校验三个必要注解.
     * <p>
     * 校验放在构造期而不是首次调用: 配置错了应该在启动时就失败,
     * 而不是等到线上第一个请求才发现"这个实体挂不了关系".
     */
    @SuppressWarnings("unchecked")
    public AbstractModelService() {
        ParameterizedType pt = (ParameterizedType) this.getClass().getGenericSuperclass();
        modelClass = (Class<T>) pt.getActualTypeArguments()[0];
        if (modelClass.isAnnotationPresent(RelationData.class)) {
            modelBaseDOClass = modelClass.getAnnotation(RelationData.class).baseDOClass();
            modelAnnotation = modelClass.getAnnotation(RelationData.class);
        } else {
            throw new RuntimeException(modelClass.getName() + "没有RelationData注解,不能使用ModeService");
        }
        // 实体必须显式标记, 否则 equals 会退回 Lombok 默认的"逐字段比较",
        // 与 BaseDO 定下的"主键相同即同一实体"不一致, 启动时直接拦下
        if (!modelClass.isAnnotationPresent(RelationalEntity.class)) {
            throw new RuntimeException(modelClass.getName() + "没有@RelationalEntity注解,不能使用ModelService");
        }
        if (!modelBaseDOClass.isAnnotationPresent(RelationalEntity.class)) {
            throw new RuntimeException(modelBaseDOClass.getName() + "没有@RelationalEntity注解,不能使用ModelService");
        }
    }

    // ------------------------------------------------------------------
    // 能力接口的访问器实现
    // ------------------------------------------------------------------

    /**
     * 每次现取主表 mapper, 不缓存到字段: service 是单例, 缓存会被并发请求互相覆盖.
     *
     * @return 主表 mapper
     */
    @Override
    @SuppressWarnings("rawtypes")
    public Mapper mapper() {
        return (Mapper) sqlSession.getMapper(modelAnnotation.baseDOMapperClass());
    }

    @Override
    public Class<T> modelClass() {
        return modelClass;
    }

    @Override
    public RelationData modelAnnotation() {
        return modelAnnotation;
    }

    @Override
    public SqlSession sqlSession() {
        return sqlSession;
    }

    @Override
    public ApplicationContext applicationContext() {
        return applicationContext;
    }

    /**
     * 取本实体对应的单表 mapper.
     *
     * @return 单表 mapper
     */
    @Override
    public Mapper<?> getMapper() {
        return mapper();
    }

    /**
     * 取本 service 管辖的 DO 类型.
     *
     * @return DO 的 Class
     */
    @Override
    public Class<?> getBaseDOClass() {
        return modelBaseDOClass;
    }

    // ------------------------------------------------------------------
    // 写方法: 事务边界
    //
    // 这些方法在能力接口里已经有 default 实现, 这里覆写只是为了把
    // @Transactional 标在具体类上——接口方法上的注解在代理场景下不可靠.
    // 方法体只有一行转发, 不要在这里加业务逻辑.
    // ------------------------------------------------------------------

    @Override
    @Transactional(rollbackFor = Exception.class)
    public T saveAutomatically(T model, boolean forceSaveNull) {
        return WriteOperations.super.saveAutomatically(model, forceSaveNull);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int delAutomaticallyByPk(String pk) {
        return WriteOperations.super.delAutomaticallyByPk(pk);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int delByConditionAutomatically(String conditionString) {
        return WriteOperations.super.delByConditionAutomatically(conditionString);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int deleteByCondition(com.mybatisflex.core.query.QueryWrapper condition) {
        return WriteOperations.super.deleteByCondition(condition);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean deleteById(String id) {
        return WriteOperations.super.deleteById(id);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean deleteByIds(String ids) {
        return WriteOperations.super.deleteByIds(ids);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public T saveOneToOneRelation(T model, java.lang.reflect.Field field) {
        return WriteOperations.super.saveOneToOneRelation(model, field);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public T saveOneToManyRelation(T model, java.lang.reflect.Field field) {
        return WriteOperations.super.saveOneToManyRelation(model, field);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public T saveManyToManyRelation(T model, java.lang.reflect.Field field) {
        return WriteOperations.super.saveManyToManyRelation(model, field);
    }
}