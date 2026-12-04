package com.redmount.template.core.exception;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * 业务异常码兜底逻辑的单元测试.
 * <p>
 * 之前码表缺项时 getException() 返回 null, 前端只能看到"未知异常".
 */
class ServiceExceptionTest {

    @Test
    @DisplayName("未登记的业务码也要有可读的异常对象")
    void unknownCodeHasFallback() {
        ServiceException e = new ServiceException(424242);
        assertNotNull(e.getException());
        assertEquals(424242, e.getException().getCode());
        assertNotNull(e.getException().getTitle());
    }
}