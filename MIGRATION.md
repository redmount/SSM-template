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
8. **接口文档**：`Swagger2Configurer` → `OpenApiConfigurer`（springdoc）；`@Api/@ApiOperation/@ApiModel/@ApiModelProperty` → `@Tag/@Operation/@Schema`。UI 路径变为 `/swagger-ui.html`，描述文件 `/v3/api-docs`（原 `doc.html` 不再提供）。
9. **配置**：`WebMvcConfigurer` 由"继承 `WebMvcConfigurationSupport`"改为"实现 `WebMvcConfigurer` 接口"，不再手动注册 FastJson 转换器、不再自行映射 swagger 静态资源；同时补上了 `NoResourceFoundException` 的 404 处理。
10. **`Application`**：去掉 `@EnableSwagger2/@EnableKnife4j/@Import(BeanValidatorPluginsConfiguration)`，改用 `@MapperScan("...base.repo","...system.repo","...repo")`；`MybatisConfigurer`（手写 SqlSessionFactory + tk MapperScanner + PageHelper 插件）整体删除，改由 `mybatis-flex` 的 yml 配置承担。
11. **`SysJobConfig`** 里重复声明的 `pk/created/updated` 已删除（与 `BaseDO` 撞列，Flex 会映射两次）。
12. **测试脚手架**：`Tester` 换成 JUnit 5（`@SpringBootTest`），`ModelCommentGenerator` 由 `tk.mybatis` 的 `MapperPlugin` 改为实现 MBG 的 `Plugin` 并输出 springdoc 注解，`lombok.var` 改为 Java 17 的 `var`。

## 三、验证结果

- `mvn clean package`：BUILD SUCCESS（main + test 全部编译通过）。
- 启动：端口 18800，18.8 秒启动完成，Druid 连接本机 `ssm` 库正常，MyBatis-Flex 打印版本横幅。
- `/testStudent?page=1&size=2` → 200，返回 `total:21`，`created/updated/clazzPk` 已正确隐藏。
- `/class/c1?relations=students` → 200，一对多关系正常装载。
- `/student/count?condition=name like '%s%'` → 200（条件字符串走 `NameUtil.transToDBCondition` 转换）。
- `PATCH /testStudent/s18`、`DELETE /testStudent/s18` → 200，`update(model,true)` / `deleteById` 生效。
- `/v3/api-docs`、`/swagger-ui.html` → 200。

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
