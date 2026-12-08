package com.redmount.template.core;

import com.redmount.template.core.exception.ServiceException;
import com.redmount.template.system.model.SysServiceException;
import com.redmount.template.system.repo.SysServiceExceptionMapper;
import org.apache.ibatis.session.SqlSession;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 异常字典加载器
 * <p>
 * 启动时把 {@code sys_service_exception} 全表读进 {@link ServiceException#ERROR_MAP},
 * 之后抛异常只写错误码, 文案统一在数据库维护, 改文案不用重新发版。
 * <p>
 * 只用一次写入, 之后全程只读, 因此直接复用普通 HashMap 即可。
 *
 * @author 朱峰
 * @date 2026年12月8日
 */
@Component
@Order(1)
public class ExceptionDictionaryLoader implements ApplicationRunner {

    private final Logger logger = LoggerFactory.getLogger(ExceptionDictionaryLoader.class);

    @Autowired
    private SqlSession sqlSession;

    @Override
    public void run(ApplicationArguments args) {
        try {
            SysServiceExceptionMapper mapper = sqlSession.getMapper(SysServiceExceptionMapper.class);
            List<SysServiceException> all = mapper.selectAll();
            ServiceException.ERROR_MAP.clear();
            for (SysServiceException item : all) {
                if (item.getCode() != null) {
                    ServiceException.ERROR_MAP.put(item.getCode(), item);
                }
            }
            logger.info("异常字典加载完成, 共 {} 条", ServiceException.ERROR_MAP.size());
        } catch (Exception e) {
            // 字典加载失败不阻断启动, 只是抛异常时拿不到文案, 会退化成"未定义错误码"
            logger.error("异常字典加载失败", e);
        }
    }
}