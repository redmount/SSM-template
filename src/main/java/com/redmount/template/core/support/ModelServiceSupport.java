package com.redmount.template.core.support;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.google.common.base.CaseFormat;
import com.mybatisflex.annotation.Column;
import com.redmount.template.core.BaseDO;
import com.redmount.template.core.Mapper;
import com.redmount.template.core.ModelService;
import com.redmount.template.core.ProjectConstant;
import com.redmount.template.core.annotation.RelationData;
import com.redmount.template.core.annotation.Validate;
import com.redmount.template.core.exception.ServiceException;
import com.redmount.template.system.model.SysServiceException;
import com.redmount.template.util.NameUtil;
import com.redmount.template.util.ReflectUtil;
import org.apache.commons.lang3.StringUtils;
import org.apache.ibatis.session.SqlSession;
import org.springframework.context.ApplicationContext;

import java.lang.reflect.Field;
import java.lang.reflect.ParameterizedType;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 实体服务的能力底座: 访问器 + 与业务无关的通用工具.
 *
 * <h2>它解决什么问题</h2>
 * 框架的实体服务原本是一个两千多行的抽象类, 查询、写入、关系装载、结构导出全挤在一个文件里.
 * Java 没有 C# 的 partial class, 无法把一个类摊到多个文件, 所以这里换成
 * "接口 + default 方法": 每个能力一个接口, 每个接口一个文件, 实现类只要 implements 就能
 * 继承全部实现, 调用方看到的 API 一行都没变.
 *
 * <p>但接口不能有实例字段, default 方法也访问不到实现类的 private 字段. 于是把
 * "实现类必须提供的东西"收敛成下面这几个抽象方法, 由 {@code AbstractModelService} 实现;
 * 其余能力接口全部通过它们拿数据, 不直接碰字段.
 *
 * <h2>使用样例</h2>
 * <pre>{@code
 * // 能力接口本身不直接实现, 业务侧仍然只继承 AbstractModelService
 * @Service
 * public class ClazzServiceImpl extends AbstractModelService<ClazzModel> implements ClazzService {
 * }
 *
 * // 在自己的 Service 里可以像以前一样直接用工具方法
 * String col = column("clazzPk");          // -> "clazz_pk"
 * List<String> pks = collectPks(clazzList);
 * }</pre>
 *
 * <h2>为什么这样拆</h2>
 * <ul>
 *     <li>按"调用方关心什么"拆, 而不是按"代码有多少行"拆: 查询、写入、关系、结构导出是四件
 *         互不相干的事, 各自演化时不该互相牵动.</li>
 *     <li>工具方法放在底座接口上, 用 default 实现, 而不是拆到工具类: 这样所有调用点写法不变
 *         ({@code column(x)} 不用改成 {@code XxxUtil.column(x)}), 拆分前后是零成本迁移.</li>
 *     <li>代价是这些工具方法在接口上必然是 public. 它们不是给业务调用的入口,
 *         但 Java 接口没有 protected, 这一点无法避免; 已在每个方法上标注"内部使用".</li>
 *     <li>它继承了 {@link ModelService}: 四个能力接口必须能"覆盖"契约里的抽象方法,
 *         而 Java 只允许子接口用 default 覆盖父接口的抽象方法. 把继承关系摆正之后,
 *         实现类只要 implements 能力接口, 契约就自动满足了.</li>
 * </ul>
 *
 * @param <T> 实体 Model 类型
 * @author 朱峰
 */
public interface ModelServiceSupport<T extends BaseDO> extends ModelService<T> {

    // ------------------------------------------------------------------
    // 抽象访问器: 实现类必须提供, 其余能力接口靠它们取数据
    // ------------------------------------------------------------------

    /**
     * 取本实体对应的单表 mapper.
     * <p>
     * 必须"每次现取", 不能在实现类里缓存成字段: service 是单例, 缓存会被并发请求互相覆盖.
     *
     * @return 主表 mapper
     */
    Mapper mapper();

    /**
     * 本 service 管辖的实体 Model 类型.
     *
     * @return Model 的 Class
     */
    Class<T> modelClass();

    /**
     * 本 service 对应的 {@link RelationData} 注解, 里面带着 DO 类型与 Mapper 类型.
     *
     * @return 类级关系注解
     */
    RelationData modelAnnotation();

    /**
     * MyBatis 的 SqlSession, 用来按 Mapper 接口现取 mapper.
     *
     * @return SqlSession
     */
    SqlSession sqlSession();

    /**
     * Spring 容器, 用来按类型取其它实体的 service(关系装载时用).
     *
     * @return ApplicationContext
     */
    ApplicationContext applicationContext();

    // ------------------------------------------------------------------
    // 由访问器派生出来的快捷方法
    // ------------------------------------------------------------------

    /**
     * 取主表的 mapper(内部使用).
     *
     * @return 主表 mapper
     */
    default Mapper mainMapper() {
        return (Mapper) sqlSession().getMapper(modelAnnotation().baseDOMapperClass());
    }

    /**
     * 按 Mapper 接口取 mapper(内部使用).
     *
     * @param mapperClass Mapper 接口
     * @return 对应 mapper
     */
    default Mapper mapperOf(Class<?> mapperClass) {
        return (Mapper) sqlSession().getMapper(mapperClass);
    }

    /**
     * 本 service 管辖的 DO 类型(内部使用).
     *
     * @return DO 的 Class
     */
    default Class<?> baseDOClass() {
        return modelAnnotation().baseDOClass();
    }

    // ------------------------------------------------------------------
    // 命名与反射工具
    // ------------------------------------------------------------------

    /**
     * 小驼峰属性名转数据库列名(内部使用).
     * <p>
     * 例: {@code clazzPk -> clazz_pk}, {@code name -> name}.
     *
     * @param javaFieldName java 属性名
     * @return 数据库列名
     */
    default String column(String javaFieldName) {
        return CaseFormat.LOWER_CAMEL.to(CaseFormat.LOWER_UNDERSCORE, javaFieldName);
    }

    /**
     * 沿继承链找属性(内部使用).
     * <p>
     * 与 {@code Class#getDeclaredField} 不同, 它会往父类走, 所以能取到写在 BaseDO 上的
     * {@code pk}/{@code created}/{@code updated}.
     *
     * @param clazz     起点类
     * @param fieldName 属性名
     * @return 属性, 找不到返回 null
     */
    default Field findField(Class<?> clazz, String fieldName) {
        for (Class<?> current = clazz; current != null && current != Object.class; current = current.getSuperclass()) {
            try {
                return current.getDeclaredField(fieldName);
            } catch (NoSuchFieldException ignored) {
                // 继续往父类找
            }
        }
        return null;
    }

    /**
     * 读对象属性值: 优先走 getter, 取不到再退回字段反射(内部使用).
     * <p>
     * Model 常常重声明父类属性(比如为了挂 {@code @Keywords} 而重写 {@code name}),
     * 这时直接读字段可能读到父类那个值为 null 的影子字段, getter 才是反序列化真正写入的那一份.
     *
     * @param obj      源对象
     * @param property 属性名
     * @return 属性值
     */
    default Object readProperty(Object obj, String property) {
        String suffix = property.substring(0, 1).toUpperCase() + property.substring(1);
        for (String prefix : new String[]{"get", "is"}) {
            try {
                java.lang.reflect.Method getter = obj.getClass().getMethod(prefix + suffix);
                return getter.invoke(obj);
            } catch (NoSuchMethodException ignored) {
                // 没有这个 getter, 换下一个前缀
            } catch (Exception e) {
                return null;
            }
        }
        return ReflectUtil.getFieldValue(obj, property);
    }

    /**
     * 取对象的主键, 没有主键属性时返回 null(内部使用).
     *
     * @param obj 实体对象
     * @return 主键字符串
     */
    default String pkOf(Object obj) {
        if (obj == null) {
            return null;
        }
        Object value = ReflectUtil.getFieldValue(obj, ProjectConstant.PRIMARY_KEY_FIELD_NAME);
        return value == null ? null : value.toString();
    }

    /**
     * 取属性声明的泛型实际类型, 非泛型属性返回属性类型本身(内部使用).
     * <p>
     * 用于 {@code List<StudentModel> students} 这类属性: 拿到的是 {@code StudentModel},
     * 而不是 {@code List}.
     *
     * @param field 属性
     * @return 元素类型
     */
    default Class<?> getDeclaredElementType(Field field) {
        if (field.getGenericType() instanceof ParameterizedType parameterizedType) {
            java.lang.reflect.Type argument = parameterizedType.getActualTypeArguments()[0];
            if (argument instanceof Class<?> clazz) {
                return clazz;
            }
        }
        return field.getType();
    }

    /**
     * 在整个继承链上找带 {@link RelationData} 注解的属性(内部使用).
     *
     * @param clazz     实体类型
     * @param fieldName 属性名
     * @return 关系属性, 找不到或不是关系属性时返回 null
     */
    default Field getRelationField(Class<?> clazz, String fieldName) {
        for (Class<?> current = clazz; current != null && current != Object.class; current = current.getSuperclass()) {
            try {
                Field field = current.getDeclaredField(fieldName);
                RelationData annotation = field.getAnnotation(RelationData.class);
                // isRelation 是"关系描述数据"容器, 由多对多装载时自动灌入, 不作为关系去查
                if (annotation != null && !annotation.isRelation()) {
                    return field;
                }
                return null;
            } catch (NoSuchFieldException ignored) {
                // 继续往父类找
            }
        }
        return null;
    }

    /**
     * 把 Model(或 DO) 复制成指定 DO 的新实例(内部使用).
     * <p>
     * 不用 {@code ReflectUtil.cloneObj}: 它遇到 Model 独有的属性(比如 studentsCount)
     * 会因为目标 DO 上没有对应的 setter 而抛异常, 然后吞掉异常返回 null,
     * 结果就是"看着成功, 其实一行没写". 这里只复制两边都有的同类型属性.
     *
     * @param source  源对象
     * @param doClass 目标 DO 类
     * @return 新的 DO 实例
     */
    default BaseDO toDO(Object source, Class<?> doClass) {
        if (source == null || doClass == null) {
            return null;
        }
        BaseDO target;
        try {
            target = (BaseDO) doClass.getDeclaredConstructor().newInstance();
        } catch (ReflectiveOperationException e) {
            throw new ServiceException("无法创建 " + doClass.getName() + " 实例");
        }
        // Model 里有为挂 @Keywords 而重声明父类属性(name)的情况: 派生类的字段先被复制,
        // 父类的同名影子字段(值为 null)随后会把它覆盖掉, 所以每个目标字段只写第一次
        Set<String> copied = new LinkedHashSet<>();
        for (Field sourceField : ReflectUtil.getFieldList(source.getClass())) {
            if (!copied.add(sourceField.getName())) {
                continue;
            }
            // _present 是输出用的只读标记, 不参与落库
            Column column = sourceField.getAnnotation(Column.class);
            if (column != null && column.ignore()) {
                continue;
            }
            Field targetField = findField(doClass, sourceField.getName());
            if (targetField == null || !targetField.getType().isAssignableFrom(sourceField.getType())) {
                // 目标表里没有这个属性, 或者类型对不上(比如 Model 上是 LocalDateTime, DO 上是 Date)
                continue;
            }
            try {
                sourceField.setAccessible(true);
                targetField.setAccessible(true);
                // 用 getter 取值: 子类可能重声明了父类属性, 直接读字段会拿到 null 的影子字段
                targetField.set(target, readProperty(source, sourceField.getName()));
            } catch (IllegalAccessException | SecurityException e) {
                // 单个属性复制不了就跳过, 不影响整体落库
            }
        }
        return target;
    }

    /**
     * 关系装载出来的可能是 DO, 而属性声明的是 Model 类型,
     * 只有转成 Model 才能在它上面继续带更下一层的关系(内部使用).
     *
     * @param value        数据库装载出来的对象
     * @param declaredType 属性声明的类型
     * @return 属性声明类型的实例
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    default Object toDeclaredType(Object value, Class<?> declaredType) {
        if (declaredType == null || declaredType.isInstance(value)) {
            initPresent(value);
            return value;
        }
        Object converted = ReflectUtil.cloneObj(value, (Class) declaredType);
        Object result = converted == null ? value : converted;
        initPresent(result);
        return result;
    }

    /**
     * 收集一批实体的主键, 去重并保持顺序(内部使用).
     *
     * @param models 实体列表
     * @return 主键列表, 没有主键的实体被忽略
     */
    default List<String> collectPks(List<?> models) {
        Set<String> pks = new LinkedHashSet<>();
        for (Object model : models) {
            String pk = ((BaseDO) model).getPk();
            if (StringUtils.isNotBlank(pk)) {
                pks.add(pk);
            }
        }
        return new ArrayList<>(pks);
    }

    /**
     * 逗号分隔的 id 串转 id 列表(内部使用).
     *
     * @param ids 形如 "1,2,3" 的字符串
     * @return id 列表
     */
    default List<String> splitIds(String ids) {
        List<String> idList = new ArrayList<>();
        if (StringUtils.isBlank(ids)) {
            return idList;
        }
        for (String id : ids.split(",")) {
            if (StringUtils.isNotBlank(id)) {
                idList.add(id.trim());
            }
        }
        return idList;
    }

    // ------------------------------------------------------------------
    // _present 相关
    // ------------------------------------------------------------------

    /**
     * 初始化实体的 {@code _present}: 这次从数据库里真实取出来的列(内部使用).
     * <p>
     * 读取统一走 {@code select *}, 所以 DO 上的列都算取出来了; Model 自己加的、
     * 不对应数据库列的属性(比如 {@code studentsCount})不算.
     * <p>
     * 已经初始化过的实体不再覆盖: 关系装载时会在列的基础上继续追加关系属性名.
     *
     * @param model 实体
     */
    default void initPresent(Object model) {
        if (!(model instanceof BaseDO entity) || entity.getPresent() != null) {
            return;
        }
        entity.setPresent(new ArrayList<>(columnsOf(entity.getClass())));
    }

    /**
     * 把关系属性名记进一个实体的 {@code _present}(内部使用).
     * <p>
     * 关系查过但是空的(比如这个班没有班主任)也要记: "查过, 是空"和"压根没查"是两件事,
     * 前者回写时可以表示"置空", 后者只是"没动".
     *
     * @param model     实体
     * @param fieldName 关系属性名
     */
    default void markPresent(Object model, String fieldName) {
        if (!(model instanceof BaseDO entity)) {
            return;
        }
        List<String> present = entity.getPresent();
        if (present == null) {
            present = new ArrayList<>(columnsOf(entity.getClass()));
            entity.setPresent(present);
        }
        if (!present.contains(fieldName)) {
            present.add(fieldName);
        }
    }

    /**
     * 批量把关系属性名记进实体的 {@code _present}(内部使用).
     *
     * @param models    实体列表
     * @param fieldName 关系属性名
     */
    default void markPresent(List<?> models, String fieldName) {
        if (models == null) {
            return;
        }
        for (Object model : models) {
            markPresent(model, fieldName);
        }
    }

    /**
     * 实体的 {@code _present} 里是否声明了某个属性(内部使用).
     *
     * @param model     实体
     * @param fieldName 属性名
     * @return 声明过则为 true
     */
    default boolean hasPresent(Object model, String fieldName) {
        if (!(model instanceof BaseDO entity)) {
            return false;
        }
        List<String> present = entity.getPresent();
        return present != null && present.contains(fieldName);
    }

    /**
     * 取对象上的 {@code _present}, 没有则返回 null(内部使用).
     *
     * @param source 实体对象
     * @return 声明的属性名列表
     */
    default List<String> presentOf(Object source) {
        return source instanceof BaseDO entity ? entity.getPresent() : null;
    }

    /**
     * 取实体对应的数据库列(属性名), 用于拼 {@code _present}(内部使用).
     * <p>
     * 排除四类:
     * <ul>
     *     <li>静态/瞬态属性(由 {@code ReflectUtil.getFieldList} 过滤)</li>
     *     <li>{@code @Column(ignore = true)} 的属性, 比如 {@code present} 自己</li>
     *     <li>系统字段 pk/created/updated/deleted, 它们由后端维护</li>
     *     <li>{@code @JsonIgnore} 与 {@code @JsonProperty(WRITE_ONLY)} 的属性, 输出里看不见,
     *         列进去只会让前端困惑</li>
     * </ul>
     *
     * @param clazz Model 或 DO 的类型
     * @return 列属性名, 保持字段声明顺序
     */
    default List<String> columnsOf(Class<?> clazz) {
        Class<?> doClass = clazz;
        RelationData annotation = clazz.getAnnotation(RelationData.class);
        if (annotation != null) {
            doClass = annotation.baseDOClass();
        }
        List<String> names = new ArrayList<>();
        List<Field> fields = ReflectUtil.getFieldList(doClass);
        if (fields == null) {
            return names;
        }
        for (Field field : fields) {
            Column column = field.getAnnotation(Column.class);
            if (column != null && column.ignore()) {
                continue;
            }
            // 系统字段不进 _present: 它们由后端维护, 客户端指定也不生效
            if (ProjectConstant.SYSTEM_FIELDS.contains(field.getName())) {
                continue;
            }
            if (field.isAnnotationPresent(JsonIgnore.class)) {
                continue;
            }
            JsonProperty jsonProperty = field.getAnnotation(JsonProperty.class);
            if (jsonProperty != null && jsonProperty.access() == JsonProperty.Access.WRITE_ONLY) {
                continue;
            }
            if (!names.contains(field.getName())) {
                names.add(field.getName());
            }
        }
        return names;
    }

    /**
     * 组装"要写哪些列, 各写什么值"(内部使用).
     * <p>
     * {@code present} 为 null 表示"把所有可写列写成 null"(一对一传空对象时的清空语义);
     * 系统字段(pk/created/updated/deleted)永远不写入; 关系属性与 Model 独有的计算属性
     * 在目标表里找不到同名列, 自然被跳过.
     *
     * @param source  源对象(Model 或 DO)
     * @param doClass 目标表 DO
     * @param present 允许写入的属性名, null 表示全列置 null
     * @return 列名(下划线)到值的映射
     */
    default Map<String, Object> columnsToWrite(Object source, Class<?> doClass, List<String> present) {
        Map<String, Object> values = new LinkedHashMap<>();
        if (present == null) {
            for (String name : columnsOf(doClass)) {
                if (ProjectConstant.SYSTEM_FIELDS.contains(name)) {
                    continue;
                }
                values.put(column(name), null);
            }
            return values;
        }
        for (String name : present) {
            if (ProjectConstant.SYSTEM_FIELDS.contains(name)) {
                continue;
            }
            if (findField(doClass, name) == null) {
                continue;
            }
            // 直接从源对象取: Model 可能重声明了父类属性(影子字段), 转成 DO 再取会拿到 null
            values.put(column(name), readProperty(source, name));
        }
        return values;
    }

    /**
     * 把"列名到值"的映射摊平成 {@code [{column, value}]} 列表(内部使用).
     * <p>
     * MyBatis 的 {@code #{values[col]}} 里 {@code col} 是 foreach 变量, 解析时取不到值,
     * 会静默绑成 null. 改成列表后走标准属性访问 {@code #{it.value}}, 取值确定.
     *
     * @param values 列名(下划线)到值的映射
     * @return 列/值对列表, 保持原顺序
     */
    default List<Map<String, Object>> toItems(Map<String, Object> values) {
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map.Entry<String, Object> entry : values.entrySet()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("column", entry.getKey());
            item.put("value", entry.getValue());
            items.add(item);
        }
        return items;
    }

    // ------------------------------------------------------------------
    // 条件与分页工具
    // ------------------------------------------------------------------

    /**
     * 将小驼峰条件转化为数据库格式条件, 不影响单引号以内的内容(内部使用).
     *
     * @param condition 小驼峰的条件
     * @return 数据库中的下划线条件
     */
    default String getDBConditionString(String condition) {
        return CaseFormat.LOWER_CAMEL.to(CaseFormat.LOWER_UNDERSCORE, condition);
    }

    /**
     * 主表查询条件的统一入口: 先转下划线列名, 再把关联路径改写成 exists 子查询(内部使用).
     * <p>
     * 只有这样, "班主任姓李" 这类跨表的条件才能在查班级时生效.
     * 列表查询、计数、条件删除三处共用, 保证语义一致.
     *
     * @param condition 前端传来的小驼峰条件
     * @return 可直接拼进 SQL 的条件片段
     */
    default String resolveMainCondition(String condition) {
        if (StringUtils.isBlank(condition)) {
            return condition;
        }
        String dbCondition = NameUtil.transToDBCondition(condition);
        return com.redmount.template.core.RelationConditionResolver.resolve(modelClass(), dbCondition);
    }

    /**
     * 由字符串条件构造 QueryWrapper(内部使用).
     *
     * @param conditionString 条件字符串
     * @return 查询包装器
     */
    default com.mybatisflex.core.query.QueryWrapper getConditionFromConditionString(String conditionString) {
        com.mybatisflex.core.query.QueryWrapper condition = com.mybatisflex.core.query.QueryWrapper.create();
        if (StringUtils.isNotBlank(conditionString)) {
            condition.and(getDBConditionString(conditionString));
        }
        return condition;
    }

    /**
     * 由关系属性与字符串条件构造 QueryWrapper(内部使用).
     *
     * @param field           关系属性
     * @param conditionString 条件字符串
     * @return 查询包装器, 属性上没有关系注解时返回 null
     */
    default com.mybatisflex.core.query.QueryWrapper getConditionByFieldAndConditionString(Field field, String conditionString) {
        RelationData annotation = field.getAnnotation(RelationData.class);
        if (annotation == null) {
            return null;
        }
        return getConditionFromConditionString(conditionString);
    }

    /**
     * 分页参数兜底: 页码小于 1 按第 1 页处理(内部使用).
     *
     * @param page 页码
     * @return 合法页码
     */
    default int normalizePage(int page) {
        return page < 1 ? 1 : page;
    }

    /**
     * 分页参数兜底: 每页条数小于 1 用默认值, 超过上限按上限处理(内部使用).
     * <p>
     * 不兜底的话 {@code LIMIT} 会收到负数/0, 数据库直接报语法错误, 前端只能看到一个 500.
     *
     * @param size 每页条数
     * @return 合法条数
     */
    default int normalizeSize(int size) {
        if (size < 1) {
            return ProjectConstant.DEFAULT_PAGE_SIZE;
        }
        return Math.min(size, ProjectConstant.MAX_PAGE_SIZE);
    }

    // ------------------------------------------------------------------
    // 保存前校验
    // ------------------------------------------------------------------

    /**
     * 保存前校验: 扫描 DO 上标了 {@link Validate} 的字符串属性, 检查长度上限(内部使用).
     *
     * @param model 输入的实体
     */
    default void validateModelToSave(T model) {
        for (Field field : modelAnnotation().baseDOClass().getDeclaredFields()) {
            if (field.isAnnotationPresent(Validate.class)) {
                if (field.getType() == String.class) {
                    validateStringField(model, field);
                }
            }
        }
    }

    /**
     * 校验单个字符串属性的长度(内部使用).
     *
     * @param model 输入的实体
     * @param field 要判断的属性
     */
    default void validateStringField(T model, Field field) {
        Validate validateAnnotation = field.getAnnotation(Validate.class);
        String value = (String) ReflectUtil.getFieldValue(model, field.getName());
        // 空值不参与长度校验: 业务上允许字段留空, 这里只负责"别超长".
        // (原来写成 assert value != null, 而 assert 默认关闭, 真为 null 时下一行会 NPE)
        if (value == null) {
            return;
        }
        if (validateAnnotation.stringMaxLength() < value.length()) {
            SysServiceException exceptionDO = new SysServiceException();
            exceptionDO.setMessage("信息长度超过限制（" + field.getName() + "）：" + validateAnnotation.stringMaxLength());
            exceptionDO.setCode(500);
            exceptionDO.setTitle("提交信息失败");
            exceptionDO.setReason(exceptionDO.getMessage());
            throw new ServiceException(exceptionDO);
        }
    }
}