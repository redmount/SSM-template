import com.redmount.template.core.ProjectConstant;
import org.apache.commons.lang3.StringUtils;
import org.mybatis.generator.api.IntrospectedColumn;
import org.mybatis.generator.api.IntrospectedTable;
import org.mybatis.generator.api.PluginAdapter;
import org.mybatis.generator.api.dom.java.*;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * MyBatis Generator 2.0 插件：把表结构翻译成 MyBatis-Flex 可用的实体。
 * <ul>
 *     <li>2.0 起 {@link org.mybatis.generator.api.Plugin} 新增了 setCommentGenerator / setKnownRuntime，
 *     直接实现接口要写一堆空方法，改为继承 {@link PluginAdapter}</li>
 *     <li>类上补 {@code @Table}，与库中列名不一致的字段补 {@code @Column}，
 *     这样生成的实体不用再手工改注解就能被 MyBatis-Flex 识别</li>
 *     <li>Mapper 接口补 {@code extends com.redmount.template.core.Mapper<T>}，直接获得 BaseMapper 的 CRUD 能力</li>
 * </ul>
 *
 * @author 朱峰
 */
public class ModelCommentGenerator extends PluginAdapter {

    // 可序列化实体
    private boolean implementSerializableInterface;
    // 字段生成枚举值
    private boolean modelFieldEnum;
    // swagger注解(OpenAPI v3)
    private boolean swaggerApiEnabled;
    // setter链式调用
    private boolean setterMethodChainEnabled;
    // lombok注解
    private boolean lombokEnabled;
    // 是否开启Mybatis自身的二级缓存
    private boolean cacheMapper;

    public ModelCommentGenerator() {
        this.implementSerializableInterface = true;
        this.modelFieldEnum = false;
        this.swaggerApiEnabled = true;
        this.setterMethodChainEnabled = false;
        this.lombokEnabled = true;
        this.cacheMapper = true;
    }

    @Override
    public boolean validate(List<String> warnings) {
        return true;
    }

    @Override
    public void setProperties(java.util.Properties properties) {
        super.setProperties(properties);
        this.implementSerializableInterface = readBoolean("implementSerializableInteface", this.implementSerializableInterface);
        this.modelFieldEnum = readBoolean("modelFieldEnum", this.modelFieldEnum);
        this.swaggerApiEnabled = readBoolean("swaggerApiEnabled", this.swaggerApiEnabled);
        this.setterMethodChainEnabled = readBoolean("setterMethodChainEnabled", this.setterMethodChainEnabled);
        this.lombokEnabled = readBoolean("lombokEnabled", this.lombokEnabled);
        this.cacheMapper = readBoolean("cacheMapper", this.cacheMapper);
    }

    private boolean readBoolean(String key, boolean defaultValue) {
        String value = this.properties.getProperty(key);
        return StringUtils.isEmpty(value) ? defaultValue : Boolean.parseBoolean(value);
    }

    @Override
    public boolean clientGenerated(Interface interfaze, IntrospectedTable introspectedTable) {
        if (this.cacheMapper) {
            interfaze.addAnnotation("@CacheNamespace");
            interfaze.addImportedType(new FullyQualifiedJavaType("org.apache.ibatis.annotations.CacheNamespace"));
        }
        // 2.0 的 XMLMAPPER 仍会生成 insert / selectByPrimaryKey 等方法，
        // 但模板真正依赖的是 core.Mapper<T> 提供的 MyBatis-Flex CRUD，这里补上继承关系
        String interfaceShortName = interfaze.getType().getShortName();
        String modelShortName = interfaceShortName.endsWith("Mapper")
                ? interfaceShortName.substring(0, interfaceShortName.length() - "Mapper".length())
                : interfaceShortName;
        interfaze.addImportedType(new FullyQualifiedJavaType(ProjectConstant.MAPPER_INTERFACE_REFERENCE));
        interfaze.addSuperInterface(new FullyQualifiedJavaType(ProjectConstant.MAPPER_INTERFACE_REFERENCE + "<" + modelShortName + ">"));
        return true;
    }

    @Override
    public boolean modelBaseRecordClassGenerated(TopLevelClass topLevelClass, IntrospectedTable introspectedTable) {
        addFlexTableAnnotation(topLevelClass, introspectedTable);
        removeInheritedFields(topLevelClass);
        impSerializableInterface(topLevelClass, introspectedTable);
        addFieldEnum(topLevelClass, introspectedTable);
        addClassComment(topLevelClass);
        swaggerApiAnnotation(topLevelClass, introspectedTable);
        addLombokAnnotation(topLevelClass);
        addTombstonedAnnotation(topLevelClass, introspectedTable);
        addRelationDataAnnotation(topLevelClass);
        dropUnusedImports(topLevelClass);
        return true;
    }

    @Override
    public boolean modelPrimaryKeyClassGenerated(TopLevelClass topLevelClass, IntrospectedTable introspectedTable) {
        addFlexTableAnnotation(topLevelClass, introspectedTable);
        impSerializableInterface(topLevelClass, introspectedTable);
        addFieldEnum(topLevelClass, introspectedTable);
        addClassComment(topLevelClass);
        swaggerApiAnnotation(topLevelClass, introspectedTable);
        return true;
    }

    @Override
    public boolean modelRecordWithBLOBsClassGenerated(TopLevelClass topLevelClass, IntrospectedTable introspectedTable) {
        addFlexTableAnnotation(topLevelClass, introspectedTable);
        impSerializableInterface(topLevelClass, introspectedTable);
        addFieldEnum(topLevelClass, introspectedTable);
        addClassComment(topLevelClass);
        swaggerApiAnnotation(topLevelClass, introspectedTable);
        return false;
    }

    @Override
    public boolean modelSetterMethodGenerated(Method method, TopLevelClass topLevelClass,
                                              IntrospectedColumn introspectedColumn, IntrospectedTable introspectedTable,
                                              ModelClassType modelClassType) {
        if (lombokEnabled) {
            return false;
        }
        if (setterMethodChainEnabled) {
            method.setReturnType(new FullyQualifiedJavaType(topLevelClass.getType().getShortName()));
            method.addBodyLine("return this;");
        }
        return true;
    }

    @Override
    public boolean modelGetterMethodGenerated(Method method, TopLevelClass topLevelClass,
                                              IntrospectedColumn introspectedColumn, IntrospectedTable introspectedTable,
                                              ModelClassType modelClassType) {
        return !lombokEnabled;
    }

    /**
     * 生成 {@code @Table("实际表名")}，并补上 MyBatis-Flex 的包导入
     */
    private void addFlexTableAnnotation(TopLevelClass topLevelClass, IntrospectedTable introspectedTable) {
        String tableName = introspectedTable.getTableConfiguration().getTableName();
        topLevelClass.addImportedType(new FullyQualifiedJavaType("com.mybatisflex.annotation.Table"));
        topLevelClass.addAnnotation("@Table(\"" + tableName + "\")");
    }

    /**
     * 删掉与父类同名的字段。
     * <p>2.0 把 TIMESTAMP 固定映射成 LocalDateTime，而模板的 created / updated 是 java.util.Date，
     * 类型对不上时生成器会把这两个字段再生成一遍，子类就会出现影子字段（还会破坏父类上的 @JsonIgnore）。
     * 这里按"父类已声明的属性一律不重复生成"的规则统一剪掉，今后父类新增字段也自动生效。</p>
     */
    private void removeInheritedFields(TopLevelClass topLevelClass) {
        FullyQualifiedJavaType superType = topLevelClass.getSuperClass().orElse(null);
        if (superType == null) {
            return;
        }
        Class<?> superClass;
        try {
            superClass = Class.forName(superType.getFullyQualifiedName(), false, getClass().getClassLoader());
        } catch (ClassNotFoundException e) {
            return;
        }
        topLevelClass.getFields().removeIf(field -> declaredIn(superClass, field.getName()));
    }

    /**
     * 字段被剪掉后，其类型对应的 import 会变成孤立导入，这里统一回收
     */
    private void dropUnusedImports(TopLevelClass topLevelClass) {
        Set<String> usedSimpleNames = new HashSet<>();
        for (Field field : topLevelClass.getFields()) {
            usedSimpleNames.add(field.getType().getShortName());
        }
        topLevelClass.getSuperInterfaceTypes().forEach(t -> usedSimpleNames.add(t.getShortName()));
        topLevelClass.getSuperClass().ifPresent(t -> usedSimpleNames.add(t.getShortName()));
        List<String> annotations = new ArrayList<>(topLevelClass.getAnnotations());
        for (Field field : topLevelClass.getFields()) {
            annotations.addAll(field.getAnnotations());
        }
        topLevelClass.getImportedTypes().removeIf(type -> {
            String simpleName = type.getShortName();
            if ("Serializable".equals(simpleName)) {
                return false;
            }
            if (usedSimpleNames.contains(simpleName)) {
                return false;
            }
            return annotations.stream().noneMatch(a -> a.contains(simpleName));
        });
    }

    private boolean declaredIn(Class<?> type, String fieldName) {
        for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
            try {
                c.getDeclaredField(fieldName);
                return true;
            } catch (NoSuchFieldException ignored) {
                // 继续往父类找
            }
        }
        return false;
    }

    private void addLombokAnnotation(TopLevelClass topLevelClass) {
        if (!lombokEnabled) {
            return;
        }
        topLevelClass.addImportedType(new FullyQualifiedJavaType("lombok.Data"));
        topLevelClass.addAnnotation("@Data");
        if (setterMethodChainEnabled) {
            topLevelClass.addImportedType(new FullyQualifiedJavaType("lombok.experimental.Accessors"));
            topLevelClass.addAnnotation("@Accessors(chain = true)");
        }
    }

    private void addTombstonedAnnotation(TopLevelClass topLevelClass, IntrospectedTable introspectedTable) {
        for (IntrospectedColumn column : introspectedTable.getAllColumns()) {
            if (ProjectConstant.TOMSTONED_FIELD.equals(column.getActualColumnName())) {
                topLevelClass.addImportedType(new FullyQualifiedJavaType(ProjectConstant.BASE_PACKAGE + ".core.annotation.Tombstoned"));
                topLevelClass.addAnnotation("@Tombstoned");
                return;
            }
        }
    }

    private void addRelationDataAnnotation(TopLevelClass topLevelClass) {
        String shortName = topLevelClass.getType().getShortName();
        topLevelClass.addImportedType(new FullyQualifiedJavaType(ProjectConstant.BASE_PACKAGE + ".core.annotation.RelationData"));
        topLevelClass.addImportedType(new FullyQualifiedJavaType(ProjectConstant.MAPPER_PACKAGE + "." + shortName + "Mapper"));
        topLevelClass.addAnnotation("@RelationData(baseDOClass = " + shortName + ".class, baseDOMapperClass = " + shortName + "Mapper.class)");
    }

    private void impSerializableInterface(TopLevelClass topLevelClass, IntrospectedTable introspectedTable) {
        if (!this.implementSerializableInterface) {
            return;
        }
        FullyQualifiedJavaType serializable = new FullyQualifiedJavaType("java.io.Serializable");
        topLevelClass.addImportedType(serializable);
        topLevelClass.addSuperInterface(serializable);

        Field serialVersionUID = new Field("serialVersionUID", new FullyQualifiedJavaType("long"));
        serialVersionUID.setVisibility(JavaVisibility.PRIVATE);
        serialVersionUID.setStatic(true);
        serialVersionUID.setFinal(true);
        serialVersionUID.setInitializationString("1L");
        topLevelClass.addField(serialVersionUID);
    }

    /**
     * 生成 springdoc(OpenAPI v3) 的实体注解，同时补 MyBatis-Flex 的 @Column
     */
    private void swaggerApiAnnotation(TopLevelClass topLevelClass, IntrospectedTable introspectedTable) {
        if (!this.swaggerApiEnabled) {
            return;
        }
        String schemaType = "io.swagger.v3.oas.annotations.media.Schema";
        topLevelClass.addImportedType(new FullyQualifiedJavaType(schemaType));
        topLevelClass.addImportedType(new FullyQualifiedJavaType(ProjectConstant.BASE_PACKAGE + ".core.annotation.Validate"));

        String remarks = introspectedTable.getRemarks().orElse("");
        remarks = remarkOf(remarks);
        if (remarks.endsWith("表")) {
            remarks = remarks.substring(0, remarks.length() - 1) + "对象";
        }
        topLevelClass.addAnnotation("@Schema(description = \"" + topLevelClass.getType().getShortName() + "（" + remarks + "）\")");

        boolean columnImported = false;
        for (Field field : topLevelClass.getFields()) {
            for (IntrospectedColumn column : introspectedTable.getAllColumns()) {
                if (!field.getName().equals(column.getJavaProperty())) {
                    continue;
                }
                // 库中列名与 Java 属性名不一致时，显式声明映射关系，避免依赖驼峰自动转换的开关
                if (!sameAsCamel(column.getActualColumnName(), column.getJavaProperty())) {
                    if (!columnImported) {
                        topLevelClass.addImportedType(new FullyQualifiedJavaType("com.mybatisflex.annotation.Column"));
                        columnImported = true;
                    }
                    field.addAnnotation("@Column(\"" + column.getActualColumnName() + "\")");
                }
                field.addAnnotation("@Schema(description = \"" + remarkOf(column.getRemarks().orElse("")) + "\")");

                List<String> validateValues = new ArrayList<>();
                if (!column.isNullable()) {
                    validateValues.add("nullable = false");
                    if ("java.lang.String".equals(field.getType().getFullyQualifiedName())) {
                        validateValues.add("stringMaxLength = " + column.getLength());
                    }
                }
                if (!validateValues.isEmpty()) {
                    field.addAnnotation("@Validate(" + StringUtils.join(validateValues, ", ") + ")");
                }
            }
        }
    }

    /**
     * 比较库中列名（UNKNOWN_CASE）与驼峰属性名，判断是否真的需要 @Column
     */
    private boolean sameAsCamel(String columnName, String javaProperty) {
        StringBuilder camel = new StringBuilder();
        boolean upperNext = false;
        for (char c : columnName.toCharArray()) {
            if (c == '_') {
                upperNext = true;
            } else if (upperNext) {
                camel.append(Character.toUpperCase(c));
                upperNext = false;
            } else {
                camel.append(Character.toLowerCase(c));
            }
        }
        return camel.toString().equals(javaProperty);
    }

    private String remarkOf(String remarks) {
        if (StringUtils.isEmpty(remarks)) {
            return "";
        }
        return remarks.replaceAll("[\r\n]", " ").trim();
    }

    private void addClassComment(TopLevelClass topLevelClass) {
        topLevelClass.addJavaDocLine("/**");
        topLevelClass.addJavaDocLine(" * 实体类请不要修改，如有改变请从数据库重新生成");
        topLevelClass.addJavaDocLine(" */");
    }

    private void addFieldEnum(TopLevelClass topLevelClass, IntrospectedTable introspectedTable) {
        if (!this.modelFieldEnum) {
            return;
        }
        String enumName = "FieldEnum";
        String javaFieldName = "javaFieldName";
        String dbFieldName = "dbFieldName";
        InnerEnum enum1 = new InnerEnum(new FullyQualifiedJavaType(enumName));
        enum1.setVisibility(JavaVisibility.PUBLIC);

        StringBuilder enumConstant = new StringBuilder();
        List<IntrospectedColumn> allColumns = introspectedTable.getAllColumns();
        int index = 0;
        for (IntrospectedColumn column : allColumns) {
            String dbName = column.getActualColumnName();
            String javaName = column.getJavaProperty();
            enumConstant.append(dbName.toUpperCase()).append("(\"").append(javaName).append("\",\"").append(dbName).append("\")");
            if (++index < allColumns.size()) {
                enumConstant.append(",\n\t\t");
            }
        }
        enum1.addEnumConstant(enumConstant.toString());

        for (String name : new String[]{javaFieldName, dbFieldName}) {
            Field field = new Field(name, new FullyQualifiedJavaType("String"));
            field.setVisibility(JavaVisibility.PRIVATE);
            enum1.addField(field);
        }

        Method constructor = new Method(enumName);
        constructor.setConstructor(true);
        constructor.setVisibility(JavaVisibility.DEFAULT);
        constructor.addParameter(new Parameter(new FullyQualifiedJavaType("String"), javaFieldName));
        constructor.addParameter(new Parameter(new FullyQualifiedJavaType("String"), dbFieldName));
        constructor.addBodyLine("this." + javaFieldName + " = " + javaFieldName + ";");
        constructor.addBodyLine("this." + dbFieldName + " = " + dbFieldName + ";");
        enum1.addMethod(constructor);

        for (String name : new String[]{javaFieldName, dbFieldName}) {
            Method getter = new Method(name);
            getter.setVisibility(JavaVisibility.PUBLIC);
            getter.setReturnType(new FullyQualifiedJavaType("String"));
            getter.addBodyLine("return " + name + ";");
            enum1.addMethod(getter);
        }

        topLevelClass.addInnerEnum(enum1);
    }

    public String getDelimiterName(String name) {
        if (name.indexOf('.') > 0) {
            name = name.substring(name.indexOf('.') + 1);
        }
        String beginningDelimiter = this.properties.getProperty("beginningDelimiter");
        String endingDelimiter = this.properties.getProperty("endingDelimiter");
        StringBuilder nameBuilder = new StringBuilder();
        if (!StringUtils.isEmpty(beginningDelimiter)) {
            nameBuilder.append(beginningDelimiter);
        }
        nameBuilder.append(name);
        if (!StringUtils.isEmpty(endingDelimiter)) {
            nameBuilder.append(endingDelimiter);
        }
        return nameBuilder.toString();
    }
}