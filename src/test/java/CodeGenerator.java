import com.google.common.base.CaseFormat;
import freemarker.template.TemplateExceptionHandler;
import org.apache.commons.lang3.StringUtils;
import org.mybatis.generator.api.MyBatisGenerator;
import org.mybatis.generator.config.*;
import org.mybatis.generator.internal.DefaultShellCallback;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.*;

import static com.redmount.template.core.ProjectConstant.*;


/**
 * 代码生成器，根据数据表名称生成对应的Model、Mapper、Service、Controller简化开发。
 */
public class CodeGenerator {
    //JDBC配置，请修改为你项目的实际配置
    // 库地址、账号可通过 -Dgenerator.jdbc.url / -Dgenerator.jdbc.user / -Dgenerator.jdbc.password 覆盖
    private static final String JDBC_URL = System.getProperty("generator.jdbc.url",
            "jdbc:mysql://localhost:3306/ssm?serverTimezone=GMT%2B8");
    private static final String JDBC_USERNAME = System.getProperty("generator.jdbc.user", "ssm");
    private static final String JDBC_PASSWORD = System.getProperty("generator.jdbc.password", "2wsx@WSX");
    private static final String JDBC_DIVER_CLASS_NAME = "com.mysql.cj.jdbc.Driver";

    // 项目在硬盘上的基础路径；-Dgenerator.project.path 可指向一个临时目录做"空跑"，
    // 用来预览生成结果而不覆盖 src 下的真实文件
    private static final String PROJECT_PATH = System.getProperty("generator.project.path", System.getProperty("user.dir"));
    private static final String TEMPLATE_FILE_PATH = System.getProperty("user.dir") + "/src/test/resources/generator/template";//模板位置

    private static final String JAVA_PATH = "/src/main/java"; //java文件路径
    private static final String RESOURCES_PATH = "/src/main/resources";//资源文件路径

    private static final String PACKAGE_PATH_SERVICE = packageConvertPath(SERVICE_PACKAGE);//生成的Service存放路径
    private static final String PACKAGE_PATH_SERVICE_IMPL = packageConvertPath(SERVICE_IMPL_PACKAGE);//生成的Service实现存放路径
    private static final String PACKAGE_PATH_CONTROLLER = packageConvertPath(CONTROLLER_PACKAGE);//生成的Controller存放路径

    private static final String AUTHOR = "CodeGenerator";//@author
    private static final String DATE = new SimpleDateFormat("yyyy/MM/dd").format(new Date());//@date

    private static final String[] SYSTEM_TABLE_NAMES = new String[]{"sys_service_exception", "sys_file"};

    public static void main(String[] args) {
        List<String> tableNames = new ArrayList<>();
        tableNames.add("r_test_teacher_t_test_clazz");
        tableNames.add("r_test_exam_t_test_teacher");
        tableNames.add("sys_service_exception");
        tableNames.add("sys_file");
        tableNames.add("test_clazz");
        tableNames.add("test_clazz_info");
        tableNames.add("test_exam");
        tableNames.add("test_exam_item");
        tableNames.add("test_exam_record");
        tableNames.add("test_student");
        tableNames.add("test_teacher");
        /// tableNames.add("sys_service_exception");
        for (String tableName : tableNames) {
            // 这个的实体已经被定义在项目内部,不允许生成,否则会由于类名相同而无法启动.
            if (Arrays.stream(SYSTEM_TABLE_NAMES).anyMatch(name -> name.equalsIgnoreCase(tableName))) {
                System.out.println(tableName + "为系统表");
                continue;
            }
            genCode(tableName);
        }
        //genCodeByCustomModelName("输入表名","输入自定义Model名称");
        Map<String, Boolean> tombstonedTableMap = new HashMap<>();
//        tombstonedTableMap.put("r_test_teacher_t_test_clazz", false);
//        tombstonedTableMap.put("sys_service_exception", false);
//        tombstonedTableMap.put("test_clazz", false);
//        // tombstonedTableMap.put("test_clazz_info", false);
//        tombstonedTableMap.put("test_student", false);
//        tombstonedTableMap.put("test_teacher", true);
        genCode(tombstonedTableMap);
    }

    public static void genCode(Map<String, Boolean> tombstonedTableMap) {
        for (String tableName : tombstonedTableMap.keySet()) {
            if (!StringUtils.startsWithIgnoreCase(tableName, "sys_")) {
                genCodeByCustomModelName(tableName, tableNameConvertUpperCamel(tableName), tombstonedTableMap.get(tableName));
            }
        }
    }

    /**
     * 通过数据表名称生成代码，Model 名称通过解析数据表名称获得，下划线转大驼峰的形式。
     * 如输入表名称 "t_user_detail" 将生成 TUserDetail、TUserDetailMapper、TUserDetailService ...
     *
     * @param tableNames 数据表名称...
     */
    public static void genCode(String... tableNames) {
        for (String tableName : tableNames) {
            genCodeByCustomModelName(tableName, tableNameConvertUpperCamel(tableName), false);
        }
    }

    /**
     * 通过数据表名称，和自定义的 Model 名称生成代码
     * 如输入表名称 "t_user_detail" 和自定义的 Model 名称 "User" 将生成 User、UserMapper、UserService ...
     *
     * @param tableName 数据表名称
     * @param modelName 自定义的 Model 名称
     */
    public static void genCodeByCustomModelName(String tableName, String modelName, Boolean isTombstoned) {
        genModelAndMapper(tableName, modelName, isTombstoned);
        genService(tableName, modelName);
        genController(tableName, modelName);
    }

    /**
     * 生成 Model 与 Mapper。
     * <p>MyBatis Generator 2.0 起配置对象只提供 Builder、MyBatisGenerator 也不再直接 new，
     * 这里整体改为 Builder 写法，回调与插件体系保持不变。</p>
     *
     * @param isLogicDeletion 保留入参仅为兼容旧调用点: 基类已合并为单一的 {@code BaseDO},
     *                        逻辑删除是它自带的能力, 生成器无需再区分
     */
    public static void genModelAndMapper(String tableName, String modelName, boolean isLogicDeletion) {
        // 所有表的 deleted 列与逻辑删除都已统一, 基类只有一个, 不再按 isLogicDeletion 分支
        String rootClass = BASE_PACKAGE + ".core.BaseDO";

        Context context = new Context.Builder()
                .withId("Potato")
                .withTargetRuntime("MyBatis3Simple")
                .withDefaultModelType(ModelType.FLAT)
                .withProperty(new Property(PropertyRegistry.CONTEXT_BEGINNING_DELIMITER, "`"))
                .withProperty(new Property(PropertyRegistry.CONTEXT_ENDING_DELIMITER, "`"))
                .withJdbcConnectionConfiguration(new JDBCConnectionConfiguration.Builder()
                        .withDriverClass(JDBC_DIVER_CLASS_NAME)
                        .withConnectionURL(JDBC_URL)
                        .withUserId(JDBC_USERNAME)
                        .withPassword(JDBC_PASSWORD)
                        .build())
                .withCommentGeneratorConfiguration(new CommentGeneratorConfiguration.Builder()
                        .withConfigurationType(FlexCommentGenerator.class.getCanonicalName())
                        .build())
                .withPluginConfiguration(new PluginConfiguration.Builder()
                        .withConfigurationType(ModelCommentGenerator.class.getCanonicalName())
                        .build())
                .withModelGeneratorConfiguration(new ModelGeneratorConfiguration.Builder()
                        .withTargetProject(PROJECT_PATH + JAVA_PATH)
                        .withTargetPackage(MODEL_PACKAGE)
                        .withProperty(new Property("rootClass", rootClass))
                        .build())
                .withSqlMapGeneratorConfiguration(new SqlMapGeneratorConfiguration.Builder()
                        .withTargetProject(PROJECT_PATH + RESOURCES_PATH)
                        .withTargetPackage("mapper/base")
                        .build())
                .withClientGeneratorConfiguration(new ClientGeneratorConfiguration.Builder()
                        .withTargetProject(PROJECT_PATH + JAVA_PATH)
                        .withTargetPackage(MAPPER_PACKAGE)
                        .withLegacyClientType(ClientGeneratorConfiguration.LegacyClientType.XML_MAPPER)
                        .build())
                .withTableConfiguration(new TableConfiguration.Builder()
                        .withTableName(tableName)
                        .withDomainObjectName(modelName)
                        .withGeneratedKey(new GeneratedKey("pk", "MySql", true))
                        .build())
                .build();

        List<String> warnings = new ArrayList<>();
        MyBatisGenerator generator;
        try {
            Configuration config = new Configuration();
            config.addContext(context);
            config.validate();

            generator = new MyBatisGenerator.Builder()
                    .withConfiguration(config)
                    .withShellCallback(new DefaultShellCallback())
                    .withOverwriteEnabled(true)
                    .build();
            warnings.addAll(generator.generateAndWrite());
        } catch (Exception e) {
            throw new RuntimeException("生成Model和Mapper失败", e);
        }

        warnings.forEach(w -> System.out.println("  [warn] " + w));
        if (generator.getGeneratedJavaFiles().isEmpty() || generator.getGeneratedXmlFiles().isEmpty()) {
            throw new RuntimeException("生成Model和Mapper失败：" + warnings);
        }
        if (StringUtils.isEmpty(modelName)) {
            modelName = tableNameConvertUpperCamel(tableName);
        }
        System.out.println(modelName + ".java 生成成功");
        System.out.println(modelName + "Mapper.java 生成成功");
        System.out.println(modelName + "Mapper.xml 生成成功");
    }

    public static void genModelAndMapper(String tableName, String modelName) {
        genModelAndMapper(tableName, modelName, false);
    }

    public static void genService(String tableName, String modelName) {
        try {
            freemarker.template.Configuration cfg = getConfiguration();

            Map<String, Object> data = new HashMap<>();
            data.put("date", DATE);
            data.put("author", AUTHOR);
            String modelNameUpperCamel = StringUtils.isEmpty(modelName) ? tableNameConvertUpperCamel(tableName) : modelName;
            data.put("modelNameUpperCamel", modelNameUpperCamel);
            data.put("modelNameLowerCamel", tableNameConvertLowerCamel(tableName));
            data.put("basePackage", BASE_PACKAGE);

            File file = new File(PROJECT_PATH + JAVA_PATH + PACKAGE_PATH_SERVICE + modelNameUpperCamel + "BaseService.java");
            if (!file.getParentFile().exists()) {
                file.getParentFile().mkdirs();
            }
            cfg.getTemplate("service.ftl").process(data,
                    new FileWriter(file));
            System.out.println(modelNameUpperCamel + "BaseService.java 生成成功");

            File file1 = new File(PROJECT_PATH + JAVA_PATH + PACKAGE_PATH_SERVICE_IMPL + modelNameUpperCamel + "BaseServiceImpl.java");
            if (!file1.getParentFile().exists()) {
                file1.getParentFile().mkdirs();
            }
            cfg.getTemplate("service-impl.ftl").process(data,
                    new FileWriter(file1));
            System.out.println(modelNameUpperCamel + "BaseServiceImpl.java 生成成功");
        } catch (Exception e) {
            throw new RuntimeException("生成Service失败", e);
        }
    }

    public static void genController(String tableName, String modelName) {
        try {
            freemarker.template.Configuration cfg = getConfiguration();

            Map<String, Object> data = new HashMap<>();
            data.put("date", DATE);
            data.put("author", AUTHOR);
            String modelNameUpperCamel = StringUtils.isEmpty(modelName) ? tableNameConvertUpperCamel(tableName) : modelName;
            data.put("baseRequestMapping", modelNameConvertMappingPath(modelNameUpperCamel));
            data.put("modelNameUpperCamel", modelNameUpperCamel);
            data.put("modelNameLowerCamel", CaseFormat.UPPER_CAMEL.to(CaseFormat.LOWER_CAMEL, modelNameUpperCamel));
            data.put("basePackage", BASE_PACKAGE);

            File file = new File(PROJECT_PATH + JAVA_PATH + PACKAGE_PATH_CONTROLLER + modelNameUpperCamel + "Controller.java");
            if (!file.getParentFile().exists()) {
                file.getParentFile().mkdirs();
            }
            //cfg.getTemplate("controller-restful.ftl").process(data, new FileWriter(file));
            cfg.getTemplate("controller-restful.ftl").process(data, new FileWriter(file));

            System.out.println(modelNameUpperCamel + "Controller.java 生成成功");
        } catch (Exception e) {
            throw new RuntimeException("生成Controller失败", e);
        }

    }

    private static freemarker.template.Configuration getConfiguration() throws IOException {
        freemarker.template.Configuration cfg = new freemarker.template.Configuration(freemarker.template.Configuration.VERSION_2_3_23);
        cfg.setDirectoryForTemplateLoading(new File(TEMPLATE_FILE_PATH));
        cfg.setDefaultEncoding("UTF-8");
        cfg.setTemplateExceptionHandler(TemplateExceptionHandler.IGNORE_HANDLER);
        return cfg;
    }

    private static String tableNameConvertLowerCamel(String tableName) {
        return CaseFormat.LOWER_UNDERSCORE.to(CaseFormat.LOWER_CAMEL, tableName.toLowerCase());
    }

    private static String tableNameConvertUpperCamel(String tableName) {
        return CaseFormat.LOWER_UNDERSCORE.to(CaseFormat.UPPER_CAMEL, tableName.toLowerCase());

    }

    private static String tableNameConvertMappingPath(String tableName) {
        tableName = tableName.toLowerCase();//兼容使用大写的表名
        return "/" + (tableName.contains("_") ? tableName.replaceAll("_", "/") : tableName);
    }

    private static String modelNameConvertMappingPath(String modelName) {
        String tableName = CaseFormat.UPPER_CAMEL.to(CaseFormat.LOWER_UNDERSCORE, modelName);
        // return tableNameConvertMappingPath(tableName);
        return "/" + tableNameConvertLowerCamel(tableName);
    }

    private static String packageConvertPath(String packageName) {
        return String.format("/%s/", packageName.contains(".") ? packageName.replaceAll("\\.", "/") : packageName);
    }

}
