package com.redmount.template.core.support;

import com.mybatisflex.core.query.QueryWrapper;
import com.mybatisflex.core.table.TableInfoFactory;
import com.redmount.template.core.BaseDO;
import com.redmount.template.core.ConditionGuard;
import com.redmount.template.core.Mapper;
import com.redmount.template.core.ProjectConstant;
import com.redmount.template.core.annotation.RelationData;
import com.redmount.template.core.exception.ServiceException;
import com.redmount.template.util.ReflectUtil;
import com.mybatisflex.annotation.Column;
import org.apache.commons.lang3.StringUtils;

import java.lang.reflect.Field;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 写入能力: 新增、按 {@code _present} 增量更新、删除.
 *
 * <h2>它负责什么</h2>
 * <ul>
 *     <li><b>单条写</b>: {@link #saveAutomatically} —— 主键为空就插、非空就按 {@code _present} 更新,
 *         并递归保存关系数据</li>
 *     <li><b>删除</b>: 五个方法, 全部由 MyBatis-Flex 改写成逻辑删除({@code deleted = 1})</li>
 *     <li><b>业务钩子</b>: {@link #beforeSaveModel} / {@link #afterSaveModel}</li>
 * </ul>
 * <p>
 * 这里没有"批量写": 老的 {@code save(List)} 只写主表、不看 {@code _present}, 与
 * {@link #saveAutomatically} 构成两套写语义, 且从未有调用方, 已整体删除。
 * 需要批量导入时由业务层循环调用 {@link #saveAutomatically}, 语义与本类保持一致。
 *
 * <h2>使用样例</h2>
 * <pre>{@code
 * // 新增: 不给 pk, 全列按提交值写入
 * ClazzModel created = service.saveAutomatically(new ClazzModel("c13", "高一(13)班"), false);
 *
 * // 增量更新: 只改 name, 提交 _present = ["name"]
 * ClazzModel patch = new ClazzModel();
 * patch.setPk("c13");
 * patch.setName("高一(13)班(改)");
 * patch.setPresent(List.of("name"));
 * service.saveAutomatically(patch, false);   // 只发 UPDATE ... SET name = ?
 * }</pre>
 *
 * <h2>为什么这样拆</h2>
 * <ul>
 *     <li>写路径是"最容易出事"的一块: 它的语义(_present、逻辑删除、事务)比读路径复杂得多,
 *         混在一个大文件里, 改读的人容易顺手改坏写.</li>
 *     <li>事务注解留在实现类上, 不留在这些 default 方法上: Spring 对接口方法上的
 *         {@code @Transactional} 在代理场景下不保证生效. 所以 {@code AbstractModelService}
 *         会把每个写方法显式覆写一遍, 只做 {@code XxxOperations.super.xxx(...)} 转发,
 *         注解标在具体类的方法上, 事务边界确定不移.</li>
 *     <li>写入语义只有一处定义({@link #updateByPresent}), 单条更新和关系子项更新共用它,
 *         不会出现"主表和子表两套 _present 解读".</li>
 * </ul>
 *
 * @param <T> 实体 Model 类型
 * @author 朱峰
 */
public interface WriteOperations<T extends BaseDO> extends QueryOperations<T> {

    /**
     * 自动保存.
     * <p>
     * 写入范围以实体的 {@code _present} 为准:
     * <ul>
     *     <li>主键为空: 强制新增(主键由后端生成), 所有列按提交值写入, 未提交的列写 null, 忽略 {@code _present}</li>
     *     <li>主键非空: 按主键更新, 只写 {@code _present} 里声明过的列;
     *         列被声明但值为 null 时就是写 null;
     *         记录不存在抛 500004, 没给 {@code _present} 抛 500005</li>
     * </ul>
     * 关系数据: 新增时全部处理; 更新时只看 {@code _present} 里出现过的关系名,
     * 值为 null 表示不动, 空列表表示清空, 有值则整体重挂.
     * <p>
     * 事务注解由实现类提供, 这里不标: 接口方法上的 {@code @Transactional} 在代理场景下不可靠.
     *
     * @param model         需要保存的数据, 带关系数据的一起保存
     * @param forceSaveNull 已废弃: 写入范围统一由 {@code _present} 决定, 保留参数仅为兼容接口
     * @return 保存之后的结果
     */
    default T saveAutomatically(T model, boolean forceSaveNull) {
        validateModelToSave(model);
        if (!beforeSaveModel(model)) {
            return model;
        }
        Mapper mainMapper = mainMapper();
        boolean isNew = StringUtils.isBlank(model.getPk());
        if (isNew) {
            model.setPk(UUID.randomUUID().toString());
            model.setCreated(new Date());
            model.setUpdated(new Date());
            mainMapper.insert(model);
        } else {
            updateByPresent(model);
        }
        List<Field> relationFields = ReflectUtil.getRelationFields(model);
        for (Field currentField : relationFields) {
            RelationData currentFieldRelationDataAnnotation = currentField.getAnnotation(RelationData.class);
            if (currentFieldRelationDataAnnotation == null || currentFieldRelationDataAnnotation.isRelation()) {
                continue;
            }
            // 更新时只处理 _present 里声明过的关系, 新增时全部处理
            if (!isNew && !hasPresent(model, currentField.getName())) {
                continue;
            }
            boolean hasValue = ReflectUtil.getFieldValue(model, currentField.getName()) != null;
            // 新增路径没有值就没必要处理; 更新路径即使是 null 也要过一遍,
            // 因为"声明了关系 + 传 null"在一对一且外键在主表时表示"解除关系"(清空外键列),
            // 这个判断交给 saveRelationDeep 内部做, 这里只负责别把它提前筛掉
            if (hasValue || !isNew) {
                saveRelationDeep(model, currentField, !isNew, 0);
            }
        }
        // 写操作返回的实体也带上 _present: 这次真正写进去的列 + 提交了值的关系属性
        initPresent(model);
        for (Field relationField : relationFields) {
            if (ReflectUtil.getFieldValue(model, relationField.getName()) != null) {
                markPresent(model, relationField.getName());
            }
        }
        return afterSaveModel(model);
    }

    /**
     * 按 {@code _present} 更新主表一行.
     * <p>
     * 校验顺序: 先看有没有声明写入范围(500005), 再看记录是否存在(500004),
     * 最后才拼列. 只带关系不带列时不会生成 {@code UPDATE ... SET WHERE ...}.
     *
     * @param model 主实体(主键非空)
     */
    default void updateByPresent(BaseDO model) {
        List<String> present = model.getPresent();
        if (present == null || present.isEmpty()) {
            throw new ServiceException(500005,
                    "更新请求需要提供 _present, 用于声明本次要写入的列");
        }
        Class<?> doClass = baseDOClass();
        String tableName = TableInfoFactory.ofEntityClass(doClass).getTableName();
        Mapper mainMapper = mainMapper();
        if (mainMapper.selectOneById(model.getPk()) == null) {
            throw new ServiceException(500004,
                    "记录 " + model.getPk() + " 在 " + tableName + " 中不存在, 无法更新");
        }
        Map<String, Object> values = columnsToWrite(model, doClass, present);
        if (values.isEmpty()) {
            return;
        }
        mainMapper.updateColumns(tableName, toItems(values), model.getPk());
    }

    /**
     * 实体上是否至少有一个可写的列值(非 null, 非关系容器属性).
     * <p>
     * MyBatis-Flex 在没有任何可更新列时会拼出 {@code UPDATE t SET  WHERE pk = ?},
     * 所以更新前先判断一下, 避免"只提交了关系数据"时抛 SQL 语法错误.
     * <p>
     * 目前主流程已由 {@code _present} 空集合提前返回覆盖, 这个方法保留给需要
     * "判断有没有东西可写"的业务场景直接调用.
     *
     * @param model 实体
     * @return true 表示至少有列需要写
     */
    default boolean hasColumnValue(Object model) {
        for (Field field : ReflectUtil.getFieldList(model.getClass())) {
            if (field.getAnnotation(RelationData.class) != null
                    || ProjectConstant.PRIMARY_KEY_FIELD_NAME.equals(field.getName())) {
                continue;
            }
            // _present 是只读标记, 不算"有列要写"
            Column column = field.getAnnotation(Column.class);
            if (column != null && column.ignore()) {
                continue;
            }
            Object value = ReflectUtil.getFieldValue(model, field.getName());
            if (value != null) {
                return true;
            }
        }
        return false;
    }

    /**
     * 真实删除单条数据.
     * <p>
     * 三步: 先把子表里指向它的外键清成 NULL, 再把本实体在所有多对多中间表里的关系行
     * <b>物理删除</b>, 最后给主表打删除标记。
     * <p>
     * 顺序不能反: 子实体解绑要在父实体还在的时候做; 中间表的行没有 {@code deleted} 列兜底,
     * 父实体先被标删的话, 那些关系行就成了既查不到、也没有主键可循的悬空数据。
     * <p>
     * 主表本身仍走逻辑删除: {@code BaseDO} 的 {@code deleted} 由 MyBatis-Flex
     * 把 {@code deleteById} 改写成 {@code update ... set deleted = 1}.
     *
     * @param pk PK
     * @return 删除的条数(只算主表)
     */
    default int delAutomaticallyByPk(String pk) {
        // 子实体只解绑, 不删: 它的业务数据还得留着, 但不能指着一个已经不存在的父
        clearChildReferences(List.of(pk));
        // 中间表物理删除, 必须显式清
        clearManyToManyRows(List.of(pk));
        Mapper mainMapper = mapperOf(modelAnnotation().baseDOMapperClass());
        return mainMapper.deleteById(pk);
    }

    /**
     * 按条件删除.
     * <p>
     * 先按同一条件查出将要删除的主键, 把它们的子实体外键清空、多对多关系行物理清掉,
     * 再批量打删除标记。多一次只取 pk 的查询, 换来库里不留孤儿行和悬空关系。
     *
     * @param conditionString 条件
     * @return 删除的条数(只算主表)
     */
    default int delByConditionAutomatically(String conditionString) {
        // 空条件等于无条件, 会整表删除; 字段白名单挡掉来路不明的标识符
        ConditionGuard.validateForDelete(conditionString, modelClass());
        Mapper mainMapper = mapperOf(modelAnnotation().baseDOMapperClass());
        QueryWrapper delCondition = QueryWrapper.create();
        // 与列表/计数共用同一套解析: 引号内内容不会被改写, 关联路径也能用
        delCondition.and(resolveMainCondition(conditionString));
        // 只取主键列: 这批行马上要被删, 没必要把整行读回来
        QueryWrapper pkQuery = QueryWrapper.create()
                .select(column(ProjectConstant.PRIMARY_KEY_FIELD_NAME))
                .and(resolveMainCondition(conditionString));
        List<String> pks = collectPks(mainMapper.selectListByQuery(pkQuery));
        clearChildReferences(pks);
        clearManyToManyRows(pks);
        // 逻辑删除由 MyBatis-Flex 接管: deleteByQuery 会改写成 update ... set deleted = 1
        return mainMapper.deleteByQuery(delCondition);
    }

    /**
     * 根据条件删除.
     * <p>
     * 契约方法, 接收已构造好的 {@link QueryWrapper}. 这一条是给内部代码用的,
     * 它不做条件守卫——需要外部入口请走 {@link #delByConditionAutomatically}.
     *
     * @param condition 查询条件
     * @return 删除的条数
     */
    default int deleteByCondition(QueryWrapper condition) {
        Mapper mainMapper = mainMapper();
        return mainMapper.deleteByQuery(condition);
    }

    /**
     * 通过主键删除(契约方法).
     * <p>
     * 只给主表打逻辑删除标记, <b>不清理多对多中间表</b>; 要连中间表一起清请用
     * {@link #delAutomaticallyByPk}.
     * <p>
     * 返回值固定为 true: 契约签名是 {@code boolean}, 语义是"没有抛异常就算成功".
     * 需要受影响行数请用 {@link #delAutomaticallyByPk}.
     *
     * @param id 主键
     * @return 恒为 true, 失败时以异常形式抛出
     */
    default boolean deleteById(String id) {
        Mapper mainMapper = mainMapper();
        mainMapper.deleteById(id);
        return true;
    }

    /**
     * 批量删除(契约方法), eg：ids -> "1,2,3,4".
     * <p>
     * 与 {@link #deleteById} 相同: 只逻辑删除主表, 不清理多对多中间表。
     *
     * @param ids id 的字符串列表, 以逗号分隔
     * @return 恒为 true, 失败时以异常形式抛出
     */
    default boolean deleteByIds(String ids) {
        Mapper mainMapper = mainMapper();
        mainMapper.deleteBatchByIds(splitIds(ids));
        return true;
    }

    /**
     * 保存自定义模型之前需要做的事.
     * <p>
     * 这里可以实现自定义的存储, 还可以通过返回值控制是否继续标准保存:
     * true 继续, false 不继续.
     *
     * @param model 自定义数据模型
     * @return 是否继续使用 save 方法进行保存
     */
    default boolean beforeSaveModel(T model) {
        return true;
    }

    /**
     * 保存自定义模型之后需要做的事.
     * <p>
     * 这里也可以实现自定义存储, 比如多线程记录、发消息等.
     *
     * @param model 保存完之后的数据模型
     * @return 保存完之后的数据模型
     */
    default T afterSaveModel(T model) {
        return model;
    }
}