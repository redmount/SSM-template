![Licence](https://img.shields.io/badge/licence-none-green.svg)



* [1. 概述](#1-概述)


  * [1.1. 技术栈](#11-技术栈)

  * [1.2. 核心能力](#12-核心能力)

* [2. 依赖与运行环境](#2-依赖与运行环境)


  * [2.1. 版本清单](#21-版本清单)

  * [2.2. 构建时必须注意的两件事](#22-构建时必须注意的两件事)

* [3. 数据层](#3-数据层)


  * [3.1. 表结构约定](#31-表结构约定)

  * [3.2. 逻辑删除](#32-逻辑删除)

  * [3.2.1. 多对多中间表是物理删除](#321-多对多中间表是物理删除)

  * [3.3. 条件守卫](#33-条件守卫)

  * [3.4. 排序](#34-排序)

* [4. 关系引擎](#4-关系引擎)


  * [4.1. 条件跨表](#41-条件跨表)

  * [4.2. 装载走 Service](#42-装载走-service)

  * [4.3. 关系排序](#43-关系排序)

* [5. 写入语义](#5-写入语义)


  * [5.1. \_present](#51-_present)

  * [5.2. 写接口](#52-写接口)

  * [5.3. 批量写](#53-批量写)

  * [5.4. 事务](#54-事务)

* [6. 控制器与实体](#6-控制器与实体)


  * [6.1. Controller](#61-controller)

  * [6.2. 实体的相等性](#62-实体的相等性)

* [7. 错误码](#7-错误码)

  * [7.1. 查不到错误码时的兜底](#71-查不到错误码时的兜底)

* [8. 部署与验证](#8-部署与验证)


  * [8.1. 上线清单](#81-上线清单)

  * [8.2. 验证结果](#82-验证结果)

* [99. 遗留问题与路线图](#99-遗留问题与路线图)

# 1. 概述

## 1.1. 技术栈



| 层次     | 选型                             | 版本             |
| ------ | ------------------------------ | -------------- |
| 运行时    | JDK (LTS)                      | 25             |
| 框架     | Spring Boot / Spring Framework | 4.1.3 / 7.0.11 |
| Web 容器 | Tomcat                         | 11             |
| 数据访问   | MyBatis-Flex                   | 1.11.8         |
| 连接池    | druid-spring-boot-4-starter    | 1.2.28         |
| 数据库    | MySQL                          | 8.4            |
| 驱动     | com.mysql:mysql-connector-j    | 26.10.0        |
| JSON   | Jackson                        | 3              |
| 接口文档   | springdoc-openapi + Scalar     | 3.2.1          |
| Token  | jjwt                           | 0.13.0         |



```
构建需要 JDK 25 与 Maven 3.9. 项目以 jar 方式部署, 启动参数只依赖 application.yml, 不额外挂配置文件.
```

## 1.2. 核心能力

框架对外提供六类能力，全部由 `AbstractController` / `AbstractModelService` 承担，业务代码只写 Model 与 Service 的差异部分:



1. **列表查询**. 分页、条件、关键字、排序四类参数可任意组合，条件与排序都支持跨表属性路径.

2. **关系装载**. 一对一、一对多、多对多，层数不限，每层批量回填，SQL 条数只与层数有关.

3. **关系写入**. 递归保存，一对一先存子再刷主，一对多按 "整表覆盖" 语义重挂.

4. **逻辑删除**. 实体继承 `BaseDO` 后，查询与删除由框架自动改写 SQL.

5. **写入范围控制**. `_present` 声明本次要写哪些字段，未声明的字段保持库中原值.

6. **统一异常**. 业务错误走字典表，开发期错误走 500000 号段，响应格式一致.



```
接口地址统一为 /实体名, 例如 /clazz、/student、/exam. 全部方法见 README 第 7 章的接口概览表.
```

# 2. 依赖与运行环境

## 2.1. 版本清单



| 组件                                | 版本              | 说明                                   |
| --------------------------------- | --------------- | ------------------------------------ |
| spring-boot-starter-parent        | 4.1.3           | Spring 7 / Tomcat 11 / Jakarta EE 11 |
| Java                              | 25 (LTS)        | 源码与目标字节码均为 25                        |
| com.mysql:mysql-connector-j       | 26.10.0         | 驱动类 `com.mysql.cj.jdbc.Driver`       |
| mybatis-flex-spring-boot4-starter | 1.11.8          | 内置分页，不依赖 PageHelper                  |
| druid-spring-boot-4-starter       | 1.2.28          | 连接池与监控                               |
| jackson                           | 3               | Boot 默认，项目不使用 FastJson               |
| springdoc-openapi                 | 3.2.1           | 描述文件 `/v3/api-docs`, 交互界面 `/scalar`  |
| jjwt                              | 0.13.0          | api /impl/jackson 三个坐标               |
| guava                             | 33.8.0-jre      | `CaseFormat` 用于驼峰与下划线互转              |
| commons-lang3 / commons-codec     | 3.22.0 / 1.23.0 | Boot 4 不统一管理，由项目显式声明                 |



```
POI 不在依赖里, 项目没有任何 Excel 导出需求. 若后续需要, 单独引入即可.
```

## 2.2. 构建时必须注意的两件事

**注解处理器要显式声明.** JDK 23 起 javac 默认不执行 classpath 上的注解处理器.

不补 `annotationProcessorPaths` 的话，Lombok 会静默失效 —— 编译不报错，但所有 `@Data`

生成的 getter/setter 全部消失，报错信息是一堆 `找不到符号 getPk()` / `setCount()`,

完全看不出根因.



```
<annotationProcessorPaths>
    <path>
        <groupId>org.projectlombok</groupId>
        <artifactId>lombok</artifactId>
        <version>${lombok.version}</version>
    </path>
</annotationProcessorPaths>
```

**打包前必须先停 java 进程.** Windows 下 jar 被占用时 `mvn package` 会失败，

且失败信息是 "无法删除 target 下的文件", 很容易误判成代码问题.

# 3. 数据层

## 3.1. 表结构约定

在 README 第 2 章的表设计规则之上，补充一条:

> 所有实体表与关系表都必须有一列 
>
> `deleted`
>
> , 类型 
>
> `tinyint(1)`
>
> , 不允许为 null, 默认 0.



```
alter table 表名 add column deleted tinyint(1) not null default 0;
```

当前 12 张表均已具备该列:



```
test_clazz            test_clazz_info       test_student
test_teacher          test_exam             test_exam_record
test_exam_item        r_test_teacher_t_test_clazz
r_test_exam_t_test_teacher
sys_file              sys_job_config        sys_service_exception
```

`sys_service_exception` 作为字典表同样遵循该约定.

## 3.2. 逻辑删除

所有实体继承同一个 `BaseDO`，逻辑删除是它自带的能力，无需任何额外注解或配置.



```
// core/BaseDO.java
@RelationalEntity
@Getter @Setter @ToString
public class BaseDO implements Serializable {
    @Id(keyType = KeyType.None) private String pk;
    @JsonIgnore private Date created;
    @JsonIgnore private Date updated;
    @Column(isLogicDelete = true) @JsonIgnore private Boolean deleted = false;
    @Column(ignore = true) @JsonProperty("_present") private List<String> present;
    // equals / hashCode 按主键实现
}
```

`@Column(isLogicDelete = true)` 让 MyBatis-Flex 接管 SQL 改写，各操作的实际效果:



| 调用                            | 生成的 SQL                                 | 说明            |
| ----------------------------- | --------------------------------------- | ------------- |
| `selectOneById(pk)`           | `... where pk = ? and deleted = 0`      | 查不到已删数据       |
| `selectListByQuery` / `count` | `... where ... and deleted = 0`         | 列表与计数口径一致     |
| `deleteById(pk)`              | `update 表 set deleted = 1 where pk = ?` | 返回 boolean    |
| `deleteByQuery(condition)`    | `update 表 set deleted = 1 where ...`    | 同上            |
| `update(entity)`              | `... where pk = ? and deleted = 0`      | 不会更新到已删行      |
| `Mapper.updateColumns`        | 手工 SQL, 尾部固定 `and deleted = 0`          | 注解 SQL 需自行补条件 |
| `Mapper.clearReference`       | 手工 SQL, 尾部固定 `and deleted = 0`          | 同上            |
| `Mapper.deleteRelationRows`   | `delete from 中间表 where 列 in (...)`       | 唯一不软删的出口      |



```
字段初始化为 false 不是可选项. 若保持 null, insert 会显式写 NULL, 直接违反 not null 约束,
新增实体全部失败.
```



```
手写的 @Update 原生 SQL 不在框架改写范围内. 新增此类 SQL 时, 必须自己带上 deleted = 0,
否则会查/改到已删除的行.
```

`deleted` 通过 `@JsonIgnore` 不对外输出，也不进 `_present`, 客户端无法直接读写该列.

### 3.2.1. 多对多中间表是物理删除

中间表（`r_test_teacher_t_test_clazz`、`r_test_exam_t_test_teacher`）存的是 "两个实体之间有没有关系"，不是业务数据，没有 "软删除后恢复" 的场景. 所以它的行从库里真删，不走逻辑删除:

- **重挂关系**: 先 `delete from 中间表 where 父列 in (...)` 真删旧行，再插新行. 同一对实体挂多少次，库里都只有一行，不产生 `deleted = 1` 的历史垃圾.
- **删除父实体**: `DELETE /clazz/{pk}` 走三步 —— 先把子表外键置 NULL，再按 `isManyToMany = true` 遍历出所有中间表把关系行真删，最后给主表打 `deleted = 1`. 顺序不能反 —— 中间表没有 `deleted` 列兜底，主表先标删就成了清不掉的悬空行.
- **按条件批量删除**: 同一套流程，先按该条件查一遍主键（只取 `pk` 列），再置空子表外键、清中间表，最后 `update ... set deleted = 1`. 返回的是主表受影响行数，子表和中间表的行数不计入.



```
中间表只有这一条删除通道: Mapper.deleteRelationRows(tableName, column, pks).
对它调用 deleteById / deleteByQuery 会被框架改写成打标记, 行还在库里, 属于误用.
```

一对多不在此列: 那种关系的外键写在子表的业务行上，删父实体不该连带删子实体，解绑只把外键置 NULL —— 见下一节.

### 3.2.2. 删父实体时子表外键置空

删掉一个班级，班里的学生不该跟着消失，但也不能继续挂在一个已删除的班级上，否则 `GET /student/{pk}?relations=clazz` 会返回一个 `deleted = 1` 的班级. 处理办法是把子表的外键列写成 NULL，子实体自己的数据原样保留:

- 命中 `@RelationData` 的一对多（如 `students`、`exams`），把子表的 `clazz_pk` 置 NULL.
- 命中一对一且外键在子表（如 `info`），同样把子表的 `clazz_pk` 置 NULL.
- 一对一外键在主表（如 `adviser`，`test_clazz.adviser_pk` 指向教师），不处理 —— 那是主表的列，随主表的逻辑删除一起废弃，教师行本身不动.
- 多对多走中间表物理删除，见上一节.

实现是 `RelationOperations.clearChildReferences(parentPks)`，按 `REFERENCE_BATCH_SIZE = 500` 分批，每批一条 `update 子表 set 外键 = null where 外键 in (...) and deleted = 0`. 所以删 1 个班级和学生有 40 条的班级，外键置空都只有 1 条 SQL. 前提是这些外键列允许 NULL，建表时必须去掉 `not null`.

三步的顺序是固定的：置空子表外键 → 清中间表 → 主表逻辑删除. 全部在同一次 `@Transactional` 里，任何一步失败整体回滚.

## 3.3. 条件守卫

条件删除的接口是 `DELETE /model?condition=...`, condition 本质上是 where 子句.

`core/ConditionGuard` 在进入 SQL 之前做两道检查:



1. **空条件直接拒.** 无条件删除不放开.

2. **字段白名单.** 剥离字符串字面量后提取标识符，跳过 SQL 关键字与函数调用，

   逐个比对「主表 DO 的字段名 + 所有直接关系目标 DO 的字段名 + 关系属性名 + pk/created/updated/deleted」.



```
白名单同时登记驼峰与下划线两种写法, 传 clazzPk 或 clazz_pk 都能通过.
跨表条件写 关系属性名.字段名, 与 condition 查询的写法保持一致.
```

不通过时抛 500006, reason 指出具体哪个字段不合法:



```
{
    "code": 500,
    "exception": {
        "code": 500006,
        "title": "条件参数非法",
        "reason": "条件中出现无法识别的字段: noSuchColumn",
        "suggest": "提供非空 condition，字段名使用实体属性名（驼峰形式），跨表条件用 关系属性名.字段名"
    },
    "message": "条件中出现无法识别的字段: noSuchColumn"
}
```



```
守卫不判断"是否命中全表". 精确判断需要对条件做 count 比对, 代价是多一次全表扫描,
收益只是拦住 1=1 这种一眼可见的写法. 当前只拦空条件与非法字段, 1=1 放行.
```

控制器层的空条件校验与 Service 层走同一个错误码 500006.

## 3.4. 排序

`orderBy` 逐项校验后拼接，支持三种写法:



```
/clazz?orderBy=name asc                   属性名, 驼峰
/clazz?orderBy=nick_name desc             列名, 下划线
/clazz?orderBy=adviser.name asc           一对一关系列
```

前两种指向同一条真实列。真实列名优先取 `@Column` 注解上写的值，注解未指定时才按驼峰转下划线推导 ——

这样 `@Column("自定义列名")` 的字段也能正常排序.

校验规则:



| 规则   | 值                                        |
| ---- | ---------------------------------------- |
| 最多几项 | 8 (`ProjectConstant.MAX_ORDER_BY_ITEMS`) |
| 方向   | 只认 `asc` / `desc`, 大小写不敏感                |
| 未知字段 | 抛 500002, reason 里列出可用字段                 |
| 关系列  | 仅一对一，见 4.3                               |

# 4. 关系引擎

## 4.1. 条件跨表

条件支持属性路径，可以直接按关联实体的字段筛选:



```
/clazz?condition=adviser.name like '%李%'                班主任姓李的班级
/clazz?condition=students.name like '%王%'                有王姓学生的班级
/clazz?condition=teachers.exams.name like '%期中%'        任课老师参与过期中考试的班级
/exam?condition=records.student.clazz.name = '高一(1)班'  指定班级的考试
```

原理是把整段谓词改写成逐层嵌套的 `exists(...)` 子查询:



```
select * from test_clazz where deleted = 0
  and exists(select 1 from test_teacher rc1
             where rc1.pk = test_clazz.adviser_pk
               and rc1.name like '%李%')
```



```
用 exists 而不是 join, 是为了不让一对多把主表行撑成多行 —— 那样分页和 count 都会错.
列表查询、/count、条件删除三处走同一个入口, 语义一致.
```

`adviser is null` 这类 "关系是否存在" 的判断同样支持：外键在主表时直接判主表列，

其余情形改写成 `not exists(...)`.

## 4.2. 装载走 Service

带出子实体时，装载动作走目标实体自己的 Service, 而不是直接查它的 Mapper.

这样每个实体可以在自己的地盘上补派生字段，框架层不感知任何业务字段.

入口是 `ModelService.listForRelationLoad(QueryWrapper, RelationLoadContext)`:



```
// core/RelationLoadContext.java
public record RelationLoadContext(Class<?> parentType, String relationField, List<String> parentKeys) {
}
```

三个参数是覆写者需要的全部上下文：谁是父实体、经由哪个关系属性装载、本批要装载哪些父主键.



```
// 在子实体自己的 ServiceImpl 里补派生字段
@Override
public List<ClazzModel> listForRelationLoad(QueryWrapper query, RelationLoadContext context) {
    List<ClazzModel> list = super.listForRelationLoad(query, context);
    fillStudentsCount(list);   // 一次 group by 批量补, 不做 N+1
    return list;
}
```

约定:



| 事项           | 规则                                                                            |
| ------------ | ----------------------------------------------------------------------------- |
| 是否必须覆写       | 不必须，未覆写时走默认实现 (直接查询目标 Mapper)                                                 |
| 默认实现返回什么     | 声明的类型 (Model), 由 DO 转换而来，便于覆写者直接 set 派生字段                                     |
| 怎么指定 Service | 字段级 `@RelationData` 上填 `baseServiceClass = XxxServiceImpl.class`              |
| 类型校验         | 装载时校验 `getBaseDOClass()` 与注解声明的 `baseDOClass` 一致，不一致抛 `IllegalStateException` |
| 框架能否内建业务字段   | 不能. `studentsCount`/`isBig` 这类字段只存在于业务 Service                                |



```
注意 baseServiceClass 的类型必须写裸类型 ModelService, 不能写 ModelService<?>.
写后者会导致 default ModelService.class 编译不过:
Class<ModelService> 不能转成 Class<? extends ModelService<?>>.
```

`/student/s001?relations=clazz` 与 `/exam/e01?relations=clazz` 都会带出

`studentsCount: 40, isBig: true`, 底层是一条 `group by clazz_pk` 的批量查询.

## 4.3. 关系排序

按关联实体的列排序，直接写在 `orderBy` 里:



```
/clazz?orderBy=adviser.name asc
/clazz?orderBy=adviser.name desc,pk asc            关系列与主表列混排
/student?orderBy=clazz.adviser.name asc            多级路径, 逐层嵌套
```

生成的是标量子查询，不是 join:



```
select ... from test_clazz where deleted = 0
order by (select ro1.name from test_teacher ro1
          where ro1.pk = test_clazz.adviser_pk and ro1.deleted = 0) asc
```



```
不用 join 的理由同上: 主表一旦 join 子表, select 列、where、count 全都要跟着改,
标量子查询只影响排序, 其余部分不动.
```

三条约束:



1. **只允许一对一关系.** 一对多、多对多没有唯一确定的值，"按学生姓名给班级排序" 没有确定语义，

   直接 500002.

2. **子查询自动带&#x20;**`deleted = 0`**.** 目标表继承 `BaseDO` 才拼，被逻辑删除的关联实体不参与排序.

3. **NULL 位置交给数据库.** 关联实体为空的记录在 asc 时排最前，与 MySQL 默认行为一致.

# 5. 写入语义

## 5.1. \_present

实体的每个字段都可能 "没提交" 和 "提交了 null" 两种状态，而这两种状态在 JSON 里长得一样.

框架用 `_present` 区分：它列出本次请求**声明要写**的属性名.



```
{
    "_present": ["name", "nickName"],
    "name": "高一(1)班",
    "nickName": "高一1班"
}
```



```
present 里没出现的字段一律不动, 出现了且值为 null 就写 null.
pk / created / updated / deleted 是系统字段, 永远不进 _present, 也永远不接受客户端写入.
```

返回体同样带 `_present`, 表示这次后端**实际装载**了哪些属性。被请求但结果为空的关系

(如 `adviser` 为 null) 也会出现在里面 —— "查过、是空" 和 "没查" 必须能区分.

## 5.2. 写接口



| 需求    | 方式    | 地址          | 语义                                   |
| ----- | ----- | ----------- | ------------------------------------ |
| 强制新增  | POST  | /clazz      | 主表 pk 置空，所有列按提交值写入，未提交的列写 null       |
| 新增或修改 | PUT   | /clazz      | 无 pk 与 POST 等效；有 pk 时按 `_present` 更新 |
| 增量修改  | PATCH | /clazz/{pk} | 按路径 pk 更新，只写 `_present` 里声明的列        |



```
需要清空某列时, 在 _present 里列出该列并传 null. 只传 null 而不写进 _present, 该列保持原值.
```

关系字段同样受 `_present` 约束:



| 提交值               | 效果               |
| ----------------- | ---------------- |
| 字段不在 `_present` 里 | 关系不动             |
| `null`            | 关系不动             |
| `[]`              | 清空该关系            |
| 有值                | 覆盖式重挂，未列出的子项解除关系 |

两种关系的 "重挂" 落库方式不同: 多对多是中间表关系行**物理删除**后重新插入（库里不留历史行），一对多是把子表外键置 **SQL NULL**（子表行本身不动）.

## 5.3. 事务

写操作的事务注解**必须标在&#x20;**`AbstractModelService`**&#x20;的方法上**, 不能标在子类:



```
Spring 是按"方法声明所在的类"查找注解的. saveAutomatically 声明在 AbstractModelService,
类级 @Transactional 挂在 ClazzServiceImpl 上, 框架找不到, 主表写成功、子表失败时不会回滚.
```

当前 11 个写方法逐一标注 `@Transactional(rollbackFor = Exception.class)`.

`POST /clazz` 带超长学生名 (>255) 返回 500, 主表无残留.

# 6. 控制器与实体

## 6.1. Controller

`AbstractController` 用泛型注入 service, 子类只需要一个类体和地址:



```
@RequestMapping("/clazz")
@RestController
public class ClazzController extends AbstractController<ClazzModel> {
}
```



```
Controller 接口里没有 init() 方法, 子类也不需要声明 service 字段.
生成模板 src/test/resources/generator/template/controller-restful.ftl 输出的就是空类体.
```

## 6.2. 实体的相等性

规则是 "主键相同即同一实体", 由 `BaseDO` 手写 `equals`/`hashCode` 实现 (只比 pk,

pk 为空时只认同一个对象，避免两个未持久化实体互相相等).

实体类需要三个注解同时到位:



```
@RelationalEntity
@Data
@EqualsAndHashCode(callSuper = true, onlyExplicitlyIncluded = true)
public class ClazzModel extends TestClazz {
}
```



```
第三个注解不能省. 只写 callSuper = true 时 Lombok 仍会把本类字段逐个比较,
onlyExplicitlyIncluded = true 才会生成"只转调父类"的实现.
AbstractModelService 构造时校验实体与 DO 都带 @RelationalEntity, 漏标直接启动失败.
```

# 7. 错误码

500000 号段用于 "开发期错误", 字典表 `sys_service_exception` 现有 7 条:



| 编码     | 标题        | 触发点                                                             |
| ------ | --------- | --------------------------------------------------------------- |
| 100001 | 登录失败      | Token 校验                                                        |
| 500001 | SQL 语法错误  | `BadSqlGrammarException`, 或 cause 链里有 `SQLSyntaxErrorException` |
| 500002 | 排序参数非法    | `applyOrderBy` 主动校验                                             |
| 500003 | 参数类型不匹配   | `MethodArgumentTypeMismatchException`                           |
| 500004 | 要更新的记录不存在 | 子实体带 pk 但库中无此记录                                                 |
| 500005 | 缺少更新范围标识  | 子实体带 pk 但请求没带 `_present`                                        |
| 500006 | 条件参数非法    | `ConditionGuard` 空条件或未知字段                                       |
| 500000 | 未知异常      | 兜底保留码: 没有业务分类的异常(空指针、连接超时等)                                       |



```
Result.code 固定 500: response.setStatus() 只接受 100~999, 六位数字放不进 HTTP 状态码,
具体业务码放在 exception.code 里.
```

新增错误码：往 `sys_service_exception` 插一行就够，**不用改代码常量**. 错误码的唯一来源是这张字典表，需要抛的地方直接写数字:

```java
throw new ServiceException(500007, "具体原因");
```

因此看到 `500004` 这类数字时不认识含义，去 `select * from sys_service_exception where code = 500004` 查，而不是翻 `ProjectConstant` —— 那个类里已经不放错误码了.

`ExceptionDictionaryLoader` 启动时把全表读进内存，之后抛异常只写错误码.

## 7.1. 查不到错误码时的兜底

字典是运行时从库里读的，所以一定有查询落空的可能：码写错、新码还没插库、字典加载失败. 这种情况不返回空壳，`ServiceException.describe(code, detail)` 统一给出兜底结果:

| 情况 | title | message | exception.code | reason |
|---|---|---|---|---|
| 字典里查得到 | 字典那一行 | 字典那一行 | 字典那一行 | 本次的 detail，没给就退回字典的 reason |
| 字典里查不到 | `未知异常` | `错误码 xxxxxx 未在字典表中定义` | **原样保留** | 本次的 detail |

关键在最后一行：**码永远带给前端**. 前端按码做分支的逻辑不该因为字典少一行就失效，事后补一行字典，同一个码的文案立刻正常，前端不用改.

连业务异常都不是的（空指针、连接超时、第三方报错），走 `WebMvcConfigurer` 的兜底分支，套上保留码 `500000`，文案仍然取自字典. 所以响应里的 `exception` 字段现在不会为 null.

# 8. 部署与验证

## 8.1. 上线清单



1. **数据库加列.** 对全部实体表与关系表执行 `add column deleted tinyint(1) not null default 0`.



```
不能跳过. 继承 BaseDO 的实体在缺列时, 所有查询都会报 Unknown column 'deleted'.
```



1. **补字典行.** 执行 `src/test/resources/sys_service_exception.sql`, 确认 500001\~500006 都在.

2. **停进程、重新打包.** 停掉占用 jar 的 java 进程，再 `mvn clean package -DskipTests`.

3. **启动并验证读接口.** 至少确认：列表 total 与库中有效行数一致、按 pk 查单条正常、带 relations 装载正常.

4. **验证写接口.** 新增 -> 更新 -> 删除 -> 确认库中 `deleted = 1` 且列表查不到.

5. **跑回归脚本.** `pwsh -NoProfile -File src/test/scripts/api_test_read.ps1`,

   同目录会刷新 `api_test_read_report.txt` 与 `.md`.



```
脚本执行前请确认服务已完全启动(约 30 秒). 服务未就绪时脚本会大面积失败,
表现为某个固定 pk 的用例集体 FAIL, 容易误判成代码回归.
```

## 8.2. 验证结果



| 项目                  | 结果                                                                             |
| ------------------- | ------------------------------------------------------------------------------ |
| `mvn clean package` | BUILD SUCCESS (main + test 全部编译通过)                                             |
| 单元测试                | 8 条通过 (EqualsSemanticsTest 6 + MapperExposureTest 2)                           |
| 读接口回归               | 63 条通过，0 失败                                                                    |
| 逻辑删除                | 新增 deleted=0 -> 删除返回 1 -> 库中 deleted=1 -> 列表 total=0 -> 按 pk 查为 null           |
| 条件守卫                | 非法字段 500006; 合法条件命中 0 行返回 200                                                  |
| 关系装载                | `/student/s001?relations=clazz` 带出 studentsCount/isBig, 一条 group by, 无 N+1     |
| 关系排序                | 按班主任姓名排序的结果与库内 left join 顺序逐条一致；跨三页拼接无错位                                       |
| 写路径冒烟               | POST -> PATCH (只改 name/nickName, detail 保持原值) -> GET -> DELETE -> 库中 deleted=1 |
| 中间表物理删除             | 同一对实体挂两次，库里仍只有 1 行且无 deleted=1 历史行；删除父实体后该实体的关系行从库中消失                     |

读接口回归覆盖 12 个分组：列表 14、分页 5、关键字 3、条件 3、排序 8、单条 3、关系 11、

多层 5、计数 3、结构 2、输出 2、装载 4.

# 99. 遗留问题与路线图

以下为当前尚未具备的能力，记录在此以免遗忘.



1. `deleteById`**&#x20;/&#x20;**`deleteByIds`**&#x20;返回 boolean.** 返回受影响行数 (只统计主表) 的改造搁置中.

2. **删除只级联多对多.** 删主实体时会物理清掉它在中间表里的关系行；一对多 / 一对一不级联，子实体保持原样 (`@RelationData` 没有 `onDelete`).

3. **没有乐观锁.** 表上没有 version 列，并发更新以最后一次提交为准.

4. `/schema`**&#x20;在非 dev 环境仍会返回.** 目前只打日志不拦截.

5. **条件守卫不判 "是否命中全表".** 只拦空条件与非法字段，`1=1` 放行.

6. **写接口零测试覆盖.** 回归脚本只覆盖读接口，写路径靠人工冒烟.

7. **逻辑删除后没有恢复入口.** `deleted = 1` 的数据只能手工改库恢复，没有 "回收站" 接口.
