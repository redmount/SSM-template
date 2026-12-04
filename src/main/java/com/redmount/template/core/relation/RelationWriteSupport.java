package com.redmount.template.core.relation;

import com.alibaba.fastjson2.JSON;
import com.redmount.template.core.BaseDO;
import com.redmount.template.core.ProjectConstant;
import com.redmount.template.core.annotation.RelationData;
import com.redmount.template.core.exception.ServiceException;
import com.redmount.template.system.model.SysServiceException;
import com.redmount.template.util.ReflectUtil;
import org.apache.commons.lang3.StringUtils;
import org.apache.ibatis.session.SqlSession;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.redmount.template.core.Mapper;
import tk.mybatis.mapper.entity.Condition;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.List;
import java.util.UUID;

/**
 * 写路径的底层工具箱: 只做"不会因为业务语义变化而变化"的事.
 * <p>
 * 这里刻意不含任何编排: 不决定谁先保存谁, 不判断关系该不该清空, 也不开事务。
 * 把这几件事收敛到一处, 是为了让 {@link RelationWriter} 只剩下"关系怎么编排"的代码,
 * 也为了避免上一版那样——mapper 解析、pk 生成、时间戳打点、载荷转换散落在关系保存的各个方法里,
 * 改一处要翻五处。
 * <p>
 * 无状态、按需 new(与 {@link RelationLoader} 一致), 不注册成 Spring Bean:
 * 它要的 {@code modelClass / sqlSession} 都是"当前这个 Service 实例"的, 单例装不下。
 */
public class RelationWriteSupport {

    private static final Logger log = LoggerFactory.getLogger(RelationWriteSupport.class);

    private final Class<?> modelClass;
    private final Class<?> baseDOClass;
    private final Class<?> baseDOMapperClass;
    private final SqlSession sqlSession;

    public RelationWriteSupport(Class<?> modelClass, Class<?> baseDOClass, Class<?> baseDOMapperClass, SqlSession sqlSession) {
        this.modelClass = modelClass;
        this.baseDOClass = baseDOClass;
        this.baseDOMapperClass = baseDOMapperClass;
        this.sqlSession = sqlSession;
    }

    /**
     * 取主表 Mapper
     */
    public Mapper mainMapper() {
        return mapperOf(baseDOMapperClass);
    }

    /**
     * 按 Mapper 类取单表 Mapper
     */
    public Mapper mapperOf(Class<?> mapperClass) {
        return (Mapper) sqlSession.getMapper(mapperClass);
    }

    /**
     * 生成新主键: 带连字符的 36 位 UUID, 所以所有主键/外键列必须 CHAR(36)
     */
    public String newPk() {
        return UUID.randomUUID().toString();
    }

    /**
     * 新增打点: 补 pk, created / updated 都盖上
     */
    public void stampInsert(BaseDO entity) {
        if (StringUtils.isBlank(entity.getPk())) {
            entity.setPk(newPk());
        }
        entity.setCreated(new Date());
        entity.setUpdated(new Date());
    }

    /**
     * 更新打点: 只动 updated
     */
    public void stampUpdate(BaseDO entity) {
        entity.setUpdated(new Date());
    }

    /**
     * 接口层入参(对象/数组) -> DO
     */
    public BaseDO toDO(Object payload, Class<?> doClass) {
        if (payload instanceof Collection<?> collection) {
            for (Object item : collection) {
                return toDO(item, doClass);
            }
            return null;
        }
        if (payload instanceof BaseDO baseDO && doClass.isInstance(baseDO)) {
            return baseDO;
        }
        if (payload == null) {
            return null;
        }
        return (BaseDO) JSON.parseObject(JSON.toJSONString(payload), doClass);
    }

    /**
     * 接口层入参(对象/数组) -> DO 列表
     */
    public List<Object> toDOList(Object payload, Class<?> doClass) {
        List<Object> result = new ArrayList<>();
        if (payload == null) {
            return result;
        }
        if (payload instanceof Collection<?> collection) {
            for (Object item : collection) {
                BaseDO child = toDO(item, doClass);
                if (child != null) {
                    result.add(child);
                }
            }
            return result;
        }
        BaseDO single = toDO(payload, doClass);
        if (single != null) {
            result.add(single);
        }
        return result;
    }

    /**
     * 判断子对象这次除了 pk 之外还带了什么要写的东西.
     * <p>
     * 只带 pk 表示"我只想把关系挂上", 这时如果它本来就在父名下, 就没有任何要写的;
     * 只要带了任意一个非空的普通字段或子关系字段, 就必须走一次保存.
     * 父外键字段由框架维护, 不作为判断依据。
     *
     * @param child           子对象
     * @param foreignKeyField 子对象上指向父实体的字段名
     * @return 有内容要写返回 true
     */
    public boolean hasAnyContentToSave(Object child, String foreignKeyField) {
        for (Field field : ReflectUtil.getFieldList(child.getClass())) {
            if (Modifier.isStatic(field.getModifiers())) {
                continue;
            }
            String fieldName = field.getName();
            if (ProjectConstant.PRIMARY_KEY_FIELD_NAME.equals(fieldName)
                    || ProjectConstant.CREATED_FIELD_NAME.equals(fieldName)
                    || ProjectConstant.UPDATED_FIELD_NAME.equals(fieldName)
                    || fieldName.equals(foreignKeyField)) {
                continue;
            }
            if (ReflectUtil.getFieldValue(child, fieldName) != null) {
                return true;
            }
        }
        return false;
    }

    /**
     * 判断实体里是否还有可以写进主表的字段
     * pk / created / updated 由框架维护, 关系字段不进主表, 都不算
     *
     * @param model 待保存的实体
     * @return 有可更新字段返回 true
     */
    public boolean hasUpdatableColumn(Object model) {
        for (Field field : ReflectUtil.getFieldList(model.getClass())) {
            if (Modifier.isStatic(field.getModifiers()) || field.getAnnotation(RelationData.class) != null) {
                continue;
            }
            String fieldName = field.getName();
            if (ProjectConstant.PRIMARY_KEY_FIELD_NAME.equals(fieldName)
                    || ProjectConstant.CREATED_FIELD_NAME.equals(fieldName)
                    || ProjectConstant.UPDATED_FIELD_NAME.equals(fieldName)) {
                continue;
            }
            if (ReflectUtil.getFieldValue(model, fieldName) != null) {
                return true;
            }
        }
        return false;
    }

    /**
     * 把子表里指向主实体的外键置为 NULL(只断关系, 不删行)
     * <p>
     * tk.mybatis 的 selective 更新会跳过 null 列, 写不进 NULL;
     * 所以先整行取出来, 只改外键列, 再按主键整行写回, 其他列不会被冲掉.
     *
     * @param mapperClass     子表的 Mapper 类型
     * @param baseDOClass     子表的 DO 类型
     * @param foreignKeyField 子表上指向主实体的字段
     * @param mainPk          主实体主键
     * @return 被摘掉外键的行数
     */
    public int detachChildrenByForeignKey(Class<?> mapperClass, Class<?> baseDOClass, String foreignKeyField, Object mainPk) {
        Mapper mapper = mapperOf(mapperClass);
        Condition condition = new Condition(baseDOClass);
        condition.createCriteria().andEqualTo(foreignKeyField, mainPk);
        List children = mapper.selectByCondition(condition);
        int detached = 0;
        if (children == null) {
            return 0;
        }
        for (Object child : children) {
            Object currentForeignKey = ReflectUtil.getFieldValue(child, foreignKeyField);
            if (currentForeignKey == null || StringUtils.isBlank(currentForeignKey.toString())) {
                continue;
            }
            ReflectUtil.setFieldValue(child, foreignKeyField, null);
            if (child instanceof BaseDO) {
                stampUpdate((BaseDO) child);
            }
            mapper.updateByPrimaryKey(child);
            detached++;
        }
        return detached;
    }

    /**
     * 业务异常: 关系不可写(字段名拼错 / 不是可写关系 / 描述数据走了定点接口)
     */
    public ServiceException relationNotWritable(String relation) {
        log.info("关系不可操作: {} relation={}", modelClass.getSimpleName(), relation);
        SysServiceException exceptionDO = new SysServiceException();
        exceptionDO.setCode(100015);
        exceptionDO.setTitle("关系不可操作");
        exceptionDO.setMessage(modelClass.getSimpleName() + " 上没有可写的关系字段: " + relation);
        exceptionDO.setReason("只有声明了 @RelationData 的实体关系支持定点挂载/解除, 关系描述数据不能用这个接口");
        exceptionDO.setSuggest("检查字段名拼写; 关系描述数据请随关系一起提交, 或用 PATCH /{pk}/{relation}/{targetPk} 更新");
        return new ServiceException(exceptionDO);
    }

    /**
     * 业务异常: 写操作没命中记录
     */
    public ServiceException recordNotFound(String pk) {
        log.info("写操作未命中记录: {} pk={}", modelClass.getSimpleName(), pk);
        SysServiceException exceptionDO = new SysServiceException();
        exceptionDO.setCode(100014);
        exceptionDO.setTitle("要修改的记录不存在");
        exceptionDO.setMessage(modelClass.getSimpleName() + " pk=" + pk);
        exceptionDO.setReason("PUT/PATCH 都是在改已有记录, 传入的 pk 必须对应一条已存在的数据");
        exceptionDO.setSuggest("确认 pk 是否正确; 需要新建请用 POST, 或使用不带 pk 的 PUT");
        return new ServiceException(exceptionDO);
    }

    /**
     * 主表 DO 类型
     */
    public Class<?> getBaseDOClass() {
        return baseDOClass;
    }

    /**
     * 主表 Mapper 类型
     */
    public Class<?> getBaseDOMapperClass() {
        return baseDOMapperClass;
    }
}
