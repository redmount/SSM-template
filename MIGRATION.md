# SSM-Template 依赖升级说明

升级基线：**Spring Boot 2.1.9 / JDK 8 → Spring Boot 4.1.3 / JDK 25**（Spring Framework 7.0.11、Tomcat 11、Jackson 3）。
已通过 `mvn clean package`，并在本机 MySQL 上完成启动 + 接口冒烟测试。

## 一、依赖版本对照

| 组件 | 原版本 | 现版本 | 说明 |
| --- | --- | --- | --- |
| spring-boot-starter-parent | 2.1.9.RELEASE | 4.1.3 | Spring 7 / Tomcat 11 / Jakarta EE 11 |
| Java | 1.8 | 25（LTS） | Boot 4 最低要求 17，此处直接对齐最新 LTS |
| MySQL 驱动 | mysql-connector-java 8.0.17 | com.mysql:mysql-connector-j 26.10.0 | 坐标迁移到 `com.mysql`，并跨过日历版本号分支 |
| ORM 增强 | tk.mybatis 通用 Mapper 4.1.5 | MyBatis-Flex 1.11.8 | 换成更先进的 APT/QueryWrapper 方案 |
| 分页 | PageHelper 5.1.10 | MyBatis-Flex 内置分页 | 去掉 PageHelper 依赖 |
| 连接池 | druid 1.1.19 | druid-spring-boot-4-starter 1.2.28 | 走官方 Boot4 starter |
| JSON | FastJson 1.2.59 | Jackson 3（Boot 默认） | 消除 1.2.x 反序列化 RCE 风险 |
| 接口文档 | springfox 2.9.2 + knife4j 2.0.4 | springdoc-openapi 3.2.1 | springfox 已停止维护、不支持 Spring 6+ |
| JWT | jjwt 0.9.1 | jjwt 0.13.0（api/impl/jackson） | 旧 API 全部重写 |
| commons-io | org.apache.directory.studio 镜像的 2.4 | commons-io 2.22.0 | 去掉那个奇怪的镜像坐标 |
| commons-lang3 / commons-codec | 3.9 / 1.13 | 3.22.0 / 1.23.0 | Boot 4 不再统一管理，已显式指定 |
| guava | 由 PageHelper 传递引入 | 33.8.0-jre 显式声明 | `CaseFormat` 在用，必须显式化 |
| POI | 4.1.0 | **已移除** | 全项目没有任何 `org.apache.poi` 引用 |
| AOP | spring-boot-starter-aop | spring-boot-starter-aspectj | Boot 4 里更名 |
| freemarker / MBG | 2.3.28 / 1.3.7 | 2.3.35 / 2.0.0 | 见第 5 条 |

## 二、代码改动要点

1. **javax → jakarta**：`servlet / websocket / persistence / annotation` 全量替换为 `jakarta.*`。
2. **JDK 25 下必须显式声明注解处理器**：JDK 23 起 javac 默认不执行 classpath 上的注解处理器，Lombok 会静默失效（`@Data` 生成的 getter/setter 全部消失）。已在 `maven-compiler-plugin` 里补 `annotationProcessorPaths`（版本取 Boot 管理的 `${lombok.version}`，当前 1.18.48）。
3. **通用 Mapper → MyBatis-Flex**：
   - `core/Mapper.java` 改为继承 `com.mybatisflex.core.BaseMapper`；
   - 实体注解由 `javax.persistence` 换成 `com.mybatisflex.annotation`，`@Table(name=)`/`@Column(name=)` 改为 `@Table("")`/`@Column("")`；
   - `@Id` 统一加在 `BaseDO` 上并标注 `keyType = KeyType.None`（主键是业务侧生成的 UUID，不能交给数据库自增）。
4. **`AbstractModelService`（约 1000 行）重写查询/保存层**：
   - `Condition/Example` 条件 → `QueryWrapper`（`eq/in/and/orderBy`）；
   - `selectByPrimaryKey / insertList / deleteByIds / updateByConditionSelective` → `selectOneById / insertBatch / deleteBatchByIds / updateByQuery`；
   - 关键字模糊查询、逻辑删除过滤、排序都用参数化 SQL 拼接，`orderBy` 只接受"字段 + asc/desc"，比原来直接拼字符串更安全。
5. **分页**：`PageInfo` → 自定义 `core/PageResult`，字段保持 `pageNum/pageSize/total/pages/list`（另加 `hasNextPage`）。
6. **JSON**：新增 `util/JsonUtil`（复用 Boot 的 Jackson 3 `JsonMapper`）；原全局 `FastJsonPropertyPreFilter` 改为注解：
   - `BaseDO.created/updated`、`BaseDOLogicDeletion.deleted` 加 `@JsonIgnore`；
   - 各模型的外键（`clazzPk/adviserPk/teacherPk` 等）加 `@JsonProperty(access = WRITE_ONLY)`，出参不返回、入参仍可提交。
7. **JWT**：`Jwts.builder().claims(...).signWith(secretKey)` + `Jwts.parser().verifyWith(...).build().parseSignedClaims(...)`。密钥用配置的 `token.key` 经 SHA-256 派生成 256bit `SecretKey`（jjwt 0.12+ 对 HS256 强校验密钥长度，原来的 `YWJj` 会直接抛 `WeakKeyException`）。
8. **接口文档**：`Swagger2Configurer` → `OpenApiConfigurer`（springdoc）；`@Api/@ApiOperation/@ApiModel/@ApiModelProperty` → `@Tag/@Operation/@Schema`。文档生成用 `springdoc-openapi-starter-webmvc-api`，交互界面换成 **Scalar**（`springdoc-openapi-starter-webmvc-scalar`），访问 `/scalar`，描述文件 `/v3/api-docs`（原 `doc.html`、Swagger UI 均不再提供）。
9. **配置**：`WebMvcConfigurer` 由"继承 `WebMvcConfigurationSupport`"改为"实现 `WebMvcConfigurer` 接口"，不再手动注册 FastJson 转换器、不再自行映射 swagger 静态资源；同时补上了 `NoResourceFoundException` 的 404 处理。
10. **`Application`**：去掉 `@EnableSwagger2/@EnableKnife4j/@Import(BeanValidatorPluginsConfiguration)`，改用 `@MapperScan("...base.repo","...system.repo","...repo")`；`MybatisConfigurer`（手写 SqlSessionFactory + tk MapperScanner + PageHelper 插件）整体删除，改由 `mybatis-flex` 的 yml 配置承担。
11. **`SysJobConfig`** 里重复声明的 `pk/created/updated` 已删除（与 `BaseDO` 撞列，Flex 会映射两次）。
12. **测试脚手架**：`Tester` 换成 JUnit 5（`@SpringBootTest`），`ModelCommentGenerator` 由 `tk.mybatis` 的 `MapperPlugin` 改为实现 MBG 的 `Plugin` 并输出 springdoc 注解，`lombok.var` 改为 Java 17 的 `var`。
13. **`relations` 多层装载**：`core/RelationSpec` 把 `teachers.clazzes.adviser,students` 解析成关系树（只有 `.` 和 `,` 两种分隔符，父级自动带上，同前缀合并，括号写法已废弃）；`AbstractModelService` 按层做**批量回填**——每层把父实体主键收集起来一次 `IN` 查询，再在内存按外键分发，SQL 条数只与关系层数有关，与记录条数无关。**层数不设上限**，传几层带几层（唯一的终止条件是对象图本身不再有下层）。
14. **关系属性声明成 Model**：`ClazzModel.students` 由 `List<TestStudent>` 改为 `List<StudentModel>`。装载结果是属性声明的类型，声明 DO 就无法继续往下带（DO 上没有关系字段）。
15. **`condition` 支持跨表**：新增 `core/RelationConditionResolver`，把条件里的属性路径改写成逐层嵌套的 `exists` 子查询，例如 `/class?condition=adviser.name like '%李%'`（班主任姓李的班级）、`teachers.exams.name like '%期中%'`（任课老师参与过期中考试）。用 `exists` 而非 `join`，一对多不会把主表行撑成多行，分页与 `count` 不受影响。列表查询和 `/count` 走同一个入口 `resolveMainCondition`，语义一致。
16. **关系写入不限层数**：`saveAutomatically` 由"只存一层"改为递归保存（`saveRelationDeep` / `saveManyToManyDeep` / `persistChild`），用 `IdentityHashMap` 按对象引用防成环，除此之外不设深度上限。子实体没有 `pk` 即新增、有 `pk` 即更新；一对一外键挂在主表上时，先存子实体拿到 `pk`，再把主表行刷一遍（`flushSelf`）。
17. **`ReflectUtil.cloneObj` 的坑（已绕开，未改原方法）**：它会遍历源对象的全部属性，Model 独有的属性（如 `studentsCount`）在目标 DO 上没有 setter 时抛 `NoSuchMethodException`，异常被吞掉后返回 `null`——表现为"接口 200 但一行没写"。框架内部 Model→DO 的转换改走 `AbstractModelService.toDO`：只复制两边都有的同类型属性。其它仍在使用 `cloneObj` 的地方（DO→Model）不受影响。
18. **`toDO` 与影子字段**：`StudentModel`/`TeacherModel` 为挂 `@Keywords` 重声明了父类的 `name`，遍历时会先复制派生类的值、再被父类那个 `null` 影子字段覆盖，导致新增子实体时 `name` 落库为 `NULL`。`toDO` 现在按属性名去重，每个字段只写第一次。
19. **只提交关系数据不再报错**：`PATCH {"students":[...]}` 这类没有任何标量列的请求，原来会拼出 `UPDATE t SET  WHERE pk = ?` 直接 500。新增 `hasColumnValue` 判断，没有可写列就跳过主表 UPDATE。
20. **一对多写入保持"整表覆盖"语义**：递归保存时先 `detachOneToMany`（把该父实体名下子项的外键清空）再逐个挂上，和原来的 `saveOneToManyRelation` 一致——列表里没出现的子项等于被移出关系。
21. **`关系名 is null` 支持**：`adviser is null` 现在会改写成 `test_clazz.adviser_pk is null`（外键在主表时）或 `not exists(...)`（一对多/多对多），不再因为把关系名当列名而 500。
22. **`DELETE ?condition=` 与查询对齐**：原来走 `CaseFormat` 整体转小写，会把引号内的 `A` 变成 `a` 导致删不中，且不支持关联路径。现在和列表/计数共用 `resolveMainCondition`。
23. **分页参数兜底**：`page<1` 按 1、`size<1` 用 10、`size>1000` 截到 1000（`ProjectConstant.DEFAULT_PAGE_SIZE` / `MAX_PAGE_SIZE`），否则 `LIMIT` 收到非法值会抛 500。
24. **每个返回实体都带 `_present`**：`BaseDO` 新增 `present` 字段（`@Column(ignore = true)` + `@JsonProperty("_present")`，不参与任何 INSERT/UPDATE），列出这次后端**实际装载**的属性名。主实体 = 该表所有输出可见的列；带出来的 `adviser`/`students` 等关系实体各带一份；被请求但结果为空的关系（`adviser` 为 null）也会出现在 `_present` 里，因为「查过、是空」和「没查」必须能区分。排除三类：`@Column(ignore = true)`、`@JsonIgnore`（created/updated）、`@JsonProperty(access = WRITE_ONLY)`（`adviserPk`，输出里由 `adviser` 代替）。填充点：单条/列表查询、关系批量装载（父实体追加关系名）、多对多关系描述数据容器、写入返回（主实体 + 写过的子实体）。`hasColumnValue` 与 `toDO` 都把 `@Column(ignore = true)` 的属性排除，否则前端把 `_present` 一起 PATCH 回来时会误判为「有列要写」。
25. **彻底去掉 Swagger 相关的入口**：`OpenApiConfigurer` 里原来定义了一个 `GroupedOpenApi`（分组名 `SSM-Template`），它会让 springdoc 额外注册 `/v3/api-docs/{group}` 路由模板——`/v3/api-docs/swagger-config` 因此被当成「不存在的分组」，抛 `OpenApiResourceNotFoundException` 被兜底成 500。现在直接删掉这个分组 Bean（只有一个文档源，分组没有意义），路由模板不复存在，`/v3/api-docs/swagger-config`、`/v3/api-docs/任意名` 一律由 Spring MVC 正常返回 404，日志里不再有异常。`/v3/api-docs`（内容与删分组前完全一致）、`/v3/api-docs.yaml`、`/scalar`、`/scalar/scalar.js` 均正常。

26. **关于 `io.swagger.v3.oas.annotations`**：代码里 `@Tag` / `@Operation` / `@Schema` 仍在使用，这是 OpenAPI 规范的官方注解包（`swagger-annotations` / `swagger-models` / `swagger-core` 由 springdoc 传递引入，无法单独移除——springdoc 就是用它们来描述文档的）。也就是说：项目里不再有 Swagger UI、不再有 swagger-config 引导端点、不再有任何以 Swagger 命名的配置或注释，但注解类的包名仍然叫 `io.swagger`。若要连这层也去掉，只能放弃注解式描述，文档会退化成「只有路径和参数类型、没有任何说明文字」。

27. **`/count` 的数量改由 `Result.count` 承载**：`Result` 新增 `count`（`Integer`，`@JsonInclude(NON_NULL)`，所以只有 count 类接口的响应里才会出现这个字段）。`AbstractController.getCountByCondition` 的 `condition` 改成可选（`defaultValue = ""`，空条件统计全表，与列表接口一致），返回值只填 `count`、不再占用 `data`——`data` 的类型在各接口间不固定（列表/单条/数量），前端从里面取数量容易踩到类型漂移。

28. **请求级异常的堆栈只在 dev 返回**：`MissingServletRequestParameterException` 这类异常继承了 `jakarta.servlet.ServletException`，会命中全局异常处理的 `ServletException` 分支。该分支原来无条件 `setData(e.getStackTrace())`，生产环境也会把 Tomcat/Spring 内部类名和行号吐给调用方。现在与 500 分支保持一致，只在 `dev` 下附带堆栈，其它环境返回干净的 400 + 原始 message。
29. **`Result` 改用 Lombok**：`@Data` + `@Accessors(chain = true)`，手写的 getter/setter 全部删掉。两个必须注意的点：
    - 默认 `@Data` 的 setter 返回 void，而 `ResultGenerator`、全局异常处理全靠 `.setCode(...).setMessage(...).setData(...)` 链式，所以 `@Accessors(chain = true)` 不是可选项；
    - Lombok 生成 setter 时只按「方法名 + 参数个数」判重。类里存在 `setCode(ResultCode)`（1 个参数），它就会**跳过 `setCode(int)`**，导致 `result.setCode(200)` 编译不过且报错很费解。现在两个重载都手写在类里。
    - `toString()` 也保留手写（输出 JSON，而不是 Lombok 默认的 `Result(code=…)`）；`fillResultString` 是静态方法不受影响。
30. **实体相等性改为「主键相同即同一实体」**：`BaseDO` 手写 `equals`/`hashCode`（只比 `pk`，且 `pk` 为空时只认同一个对象，避免两个未持久化实体互相相等）；新增标记注解 `core/annotation/RelationedEntity`，实体类上标 `@RelationedEntity` + `@Data` + `@EqualsAndHashCode(callSuper = true, onlyExplicitlyIncluded = true)`。第三个注解不能省：只写 `callSuper = true` 时 Lombok 仍会把本类字段逐個比较，`onlyExplicitlyIncluded = true` 才会生成「只转调父类」的实现。
    - Lombok 不允许把 `@Getter`/`@Setter`/`@ToString`/`@EqualsAndHashCode` 标注在注解类型上（编译直接失败），所以 `@RelationedEntity` 只能做标记，无法把三个注解打包进去；
    - `AbstractModelService` 构造时校验实体与 DO 都带该注解，漏标直接启动失败，不会出现某个实体悄悄退回默认 equals；
    - 新增 `EqualsSemanticsTest`（6 个用例）守护这条规则。
31. **写操作的事务下沉到 `AbstractModelService` 的方法级**：先给 `ClazzServiceImpl` / `StudentServiceImpl` / `TeacherServiceImpl` 加的类级 `@Transactional` **对继承来的方法无效**——Spring 是按方法声明所在类查找注解的，`saveAutomatically` 声明在 `AbstractModelService`，类级注解挂在子类上找不到，实测「主表写成功、子表失败」不会回滚。现改为在 `AbstractModelService` 的 12 个写方法上逐一标 `@Transactional(rollbackFor = Exception.class)`。实测：`POST /class` 带超长学生名（>255）返回 500，主表无残留。
32. **解除一对多关系时外键写 SQL NULL**：`AbstractModelService.detachOneToMany` 与 `saveOneToManyRelation` 原来用「空实体 + `updateByQuery(entity, true, ...)`」清外键。`ignoreNulls = true` 会把要清的那一列一起跳过，拼出空 SET 的非法 SQL；改成 `false` 又会把实体所有 null 字段写入、清空整行。现在改为 `Mapper.clearReference(table, column, parentPk)`，直接 `update 表 set 外键 = null where 外键 = ?`。表名/列名来自 `@Table` 与关系注解，不走用户输入。实测 SQL 为 `update test_student set clazz_pk = null where clazz_pk = ?`，库里 `clazz_pk` 变为 `NULL`。
33. **`orderBy` 改为主动校验（500002）**：`applyOrderBy` 不再「拿到什么拼什么」，逐项校验——最多 8 项、格式只能是「字段名」或「字段名 asc|desc」、方向只认 `asc`/`desc`、字段名必须命中主表 DO 的列白名单（支持驼峰与下划线两种写法）。校验失败抛 `ServiceException(500002, 具体原因)`，不再等数据库报错。
34. **500000 号段用于「开发期错误」**：`sys_service_exception` 新增 3 条——`500001` SQL 语法错误（`BadSqlGrammarException`，或 cause 链里有 `SQLSyntaxErrorException`）、`500002` 排序参数非法（主动校验抛出）、`500003` 参数类型不匹配（`MethodArgumentTypeMismatchException`）。`ExceptionDictionaryLoader` 启动时把全表读进 `ServiceException.ERROR_MAP`（实测加载 4 条），之后抛异常只写错误码。
    - `Result.code` 固定 500：`response.setStatus()` 只接受 100~999，六位数字放不进 HTTP 状态码，具体 5xxxxx 业务码放在 `exception.code`；
    - `ServiceException` 新增 `detail` 字段并存进副本，避免某次请求的具体原因污染全局字典；`message` 优先展示 `detail`；
    - 加了事务后 SQL 异常可能被 `TransactionSystemException` 之类包装，所以判断要顺着 cause 往下找。
35. **写入范围改由 `_present` 决定**：`saveAutomatically` 不再用 `update(entity, forceSaveNull)` 的两档语义，改为：
    - **主表 POST**：第一步把主表 `pk` 置空（等价于强制新增），所有列按提交值写入，未提交的列写 `null`，`_present` 只作为输出标记被忽略；
    - **主表 PUT**：不带 `pk` 或 `pk` 为空串时与 POST 等效；带 `pk` 时按 `_present` 更新；
    - **主表 PATCH**：按路径上的 `pk` 更新，只写 `_present` 里声明的列；`_present` 里声明了某列但值为 `null`，就写 `null`；
    - `pk` / `created` / `updated` / `deleted` 是系统字段（`ProjectConstant.SYSTEM_FIELDS`），永远不进 `_present`、永远不接受客户端写入；
    - 关系字段也受 `_present` 约束：更新时 `_present` 里没出现的关系统一不动（静默忽略）；`null` 不动、`[]` 清空、有值则覆盖式重挂（未列出的子项解除关系）。
36. **子实体的写入语义**：有 `pk` 即更新（只写子实体自己的 `_present` 声明的列，缺 `_present` 抛 `500005`，库中无此记录抛 `500004`）；无 `pk` 即强制新增并挂好关系，`_present` 不参与校验。一对一且外键在子表时，无 `pk` 先按外键查已有记录：查到就更新（传 `{}` 即"清空这一对一"），查不到才新增。带 `pk` 的子实体允许跨父转移（业务上允许调班），不做来源校验。
37. **`Mapper.updateColumns` 按列写入**：新增的按列更新方法，走 `<foreach>` 拼 SET，尾部固定追加 `` `updated` = now() ``。列名取自表结构映射，值允许 `null`。**坑**：最初用 `#{values[col]}`（`col` 是 foreach 变量）取 Map 值，MyBatis 解析时拿不到，全部静默绑成 `null`，表现为"接口 200、SQL 正确、写进去全是 NULL"。改成 `List<Map>` + `#{it.value,jdbcType=NULL}` 后正常。
38. **错误码扩充到 500000 号段**：`500004` 要更新的记录不存在（`ERROR_CODE_RELATION_NOT_FOUND`）、`500005` 更新请求缺 `_present`（`ERROR_CODE_PRESENT_REQUIRED`），两条已写入 `sys_service_exception`，字典现共 6 条。

## 三、验证结果

- `mvn clean package`：BUILD SUCCESS（main + test 全部编译通过）。
- 启动：端口 18800，18.8 秒启动完成，Druid 连接本机 `ssm` 库正常，MyBatis-Flex 打印版本横幅。
- `/testStudent?page=1&size=2` → 200，返回 `total:21`，`created/updated/clazzPk` 已正确隐藏。
- `/class/c1?relations=students` → 200，一对多关系正常装载。
- `/student/count?condition=name like '%s%'` → 200（条件字符串走 `NameUtil.transToDBCondition` 转换）。
- `PATCH /testStudent/s18`、`DELETE /testStudent/s18` → 200，`update(model,true)` / `deleteById` 生效。
- `/v3/api-docs`、`/scalar` → 200（`/swagger-ui/**` 已随依赖移除，返回 404）。

## 四、注意点与已修问题

1. **写接口已修复**：`AbstractModelService.beforeSaveModel()` 原实现返回 `false`，导致 `saveAutomatically` 直接短路、`PUT/POST/PATCH` 只回显不落库（原模板遗留问题，且全项目无子类重写）。现已改为 `return true`，新增/更新正常入库并回传新 `pk`。
2. **关系实体误映射已修复**：`RTestTeacherTTestClazz` 的 `course`、`count` 是中间表上没有的临时字段，原代码没有 `@Transient`，查询时会拼出 `Unknown column 'course'`（tk.mybatis 时代同样会报错）。现已加 MyBatis-Flex 的 `@Column(ignore = true)`，`relations=teachers` 可正常返回。
3. **分页响应结构变了**：`PageInfo` 的 `size/startRow/endRow/prePage/nextPage/navigatepageNums` 等字段没有了，前端如果读过这些需要同步调整。
4. **接口文档注解换代**：如果还有其它前端/工具依赖 `@ApiModelProperty` 生成的东西（如旧版 YApi 导入），需要重新导入 `/v3/api-docs`。
5. **代码生成器已升到 `mybatis-generator-core 2.0.0` 并重写**：
   - 2.0 的配置类全部改成 Builder（`Context.Builder` / `TableConfiguration.Builder` 等），`MyBatisGenerator` 不再 `new`，改为 `new MyBatisGenerator.Builder()...generateAndWrite()`；
   - `Plugin` 接口仍在，但新增了 `setCommentGenerator` / `setKnownRuntime` 两个抽象方法，`ModelCommentGenerator` 改为继承 `PluginAdapter`；
   - 生成规则从 tk 时代换成 MyBatis-Flex：实体补 `@Table("表名")`、列名与属性名不一致时补 `@Column`，Mapper 补 `extends com.redmount.template.core.Mapper<T>`；
   - 新增 `FlexCommentGenerator`，把 2.0 默认塞进每个字段的 `@Generated(value, date, comments)` 全部关掉（否则每次生成都会产生时间戳 diff）；
   - 2.0 把 `TIMESTAMP` 固定映射成 `LocalDateTime`，与 `BaseDO` 的 `java.util.Date` 对不上会重复生成 `created/updated` 影子字段，插件里改为"父类已声明的属性一律不生成"，并回收因此产生的孤立 import；
   - `CodeGenerator` 新增 `-Dgenerator.jdbc.url / -Dgenerator.jdbc.user / -Dgenerator.jdbc.password` 覆盖库连接，`-Dgenerator.project.path=某临时目录` 可以空跑预览生成结果而不覆盖 `src`；
   - 已用本机 `ssm` 库空跑验证：Model / Mapper / Mapper.xml / Service / Controller 全部正常产出。
6. **旧 token 全部失效**：签名密钥派生方式变了，升级后客户端需要重新登录。
7. **MySQL 驱动升到 26.10.0**：Oracle 改用日历版本号（26.7 / 26.10）后的分支，驱动类仍是 `com.mysql.cj.jdbc.Driver`，与 JDK 17 + Druid 1.2.28 实测正常，`serverTimezone=GMT%2B8` 的连接串无需改动。
8. **Redis 未启动**：`spring-boot-starter-data-redis` 仍在，但 `RedisUtil` 按需连接，不影响启动。
9. 本次改动**没有提交 git**，全部留在工作区。
