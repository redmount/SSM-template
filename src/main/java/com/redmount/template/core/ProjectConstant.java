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
     * 分页参数非法时使用的默认每页条数
     */
    public static final int DEFAULT_PAGE_SIZE = 10;

    /**
     * 每页条数上限, 防止前端一次拉全表
     */
    public static final int MAX_PAGE_SIZE = 1000;

    /**
     * order by 允许的最大排序项数, 防止拿排序参数堆 SQL 片段
     */
    public static final int MAX_ORDER_BY_ITEMS = 8;

    /**
     * 关系写入的最大嵌套层数, 只用于防止异常深的请求打爆栈.
     * 正常业务 5 层以内足够.
     */
    public static final int MAX_RELATION_DEPTH = 32;

    /**
     * 开发期错误码段: 5xxxxx
     * <p>
     * 这类错误说明代码本身写错了(列名对不上、排序参数没校验住、参数类型不匹配),
     * 不是调用方的业务问题, 排查时优先看日志。
     */
    public static final int ERROR_CODE_SQL_SYNTAX = 500001;

    public static final int ERROR_CODE_ORDER_BY = 500002;

    public static final int ERROR_CODE_ARGUMENT_TYPE = 500003;

    /**
     * 要更新的记录在库里不存在(主表或子实体都适用)
     */
    public static final int ERROR_CODE_RELATION_NOT_FOUND = 500004;

    /**
     * 更新请求没有提供 {@code _present}, 无法确定要写哪些列
     */
    public static final int ERROR_CODE_PRESENT_REQUIRED = 500005;

    /**
     * condition 片段非法: 空条件, 或出现无法识别的字段名
     */
    public static final int ERROR_CODE_CONDITION_ILLEGAL = 500006;

    /**
     * 系统字段: 永远不写进 {@code _present}, 也不接受客户端指定
     */
    public static final java.util.Set<String> SYSTEM_FIELDS =
            java.util.Set.of(PRIMARY_KEY_FIELD_NAME, "created", "updated", TOMSTONED_FIELD);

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
