package com.redmount.template.core;

/**
 * 项目常量
 *
 * @author 朱峰
 * @date 2018年11月12日
 */
public final class ProjectConstant {

    /**
     * 逻辑删除的标记
     */
    public static final String TOMSTONED_FIELD = "deleted";

    public static final String PRIMARY_KEY_FIELD_NAME = "pk";

    /**
     * 创建时间字段
     */
    public static final String CREATED_FIELD_NAME = "created";

    /**
     * 更新时间字段
     */
    public static final String UPDATED_FIELD_NAME = "updated";

    /**
     * 项目名称,会作为JWT token的签发者
     */
    public static final String PROJECT_NAME = "SSM-Template";
    /**
     * 生成代码所在的基础包名称，可根据自己公司的项目修改（注意：这个配置修改之后需要手工修改src目录项目默认的包路径，使其保持一致，不然会找不到类）
     */
    public static final String BASE_PACKAGE = "com.redmount.template";

    /**
     * 生成的Model所在包
     */
    public static final String MODEL_PACKAGE = BASE_PACKAGE + ".base.model";

    /**
     * 生成的Mapper所在包
     */
    public static final String MAPPER_PACKAGE = BASE_PACKAGE + ".base.repo";
    /**
     * 生成的Service所在包
     */
    public static final String SERVICE_PACKAGE = BASE_PACKAGE + ".base.service";
    /**
     * 生成的ServiceImpl所在包
     */
    public static final String SERVICE_IMPL_PACKAGE = SERVICE_PACKAGE + ".impl";
    /**
     * 生成的Controller所在包
     */
    public static final String CONTROLLER_PACKAGE = BASE_PACKAGE + ".base.controller";
    /**
     * Mapper插件基础接口的完全限定名
     */
    public static final String MAPPER_INTERFACE_REFERENCE = BASE_PACKAGE + ".core.Mapper";
}
