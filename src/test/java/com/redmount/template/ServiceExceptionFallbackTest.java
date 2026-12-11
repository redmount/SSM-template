package com.redmount.template;

import com.redmount.template.core.exception.ServiceException;
import com.redmount.template.system.model.SysServiceException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 异常兜底规则的守护测试
 * <p>
 * 规则两条:
 * <ol>
 *   <li>字典里查得到 → 用字典文案, 只把本次原因写进 reason, 不改全局字典;</li>
 *   <li>查不到 → 标题统一为"未知异常", 但错误码必须原样保留给前端.</li>
 * </ol>
 * 谁要是把 {@code describe} 改回"查不到就返回 null", 这里立刻会红。
 *
 * @author 朱峰
 * @date 2026年12月10日
 */
class ServiceExceptionFallbackTest {

    @AfterEach
    void clearDictionary() {
        ServiceException.ERROR_MAP.clear();
    }

    @Test
    @DisplayName("查不到错误码: 标题是未知异常, 错误码原样保留")
    void unknownCodeKeepsTheCodeAndUsesFallbackTitle() {
        SysServiceException described = ServiceException.describe(999999, "这一次的具体原因");
        assertEquals(999999, described.getCode());
        assertEquals(ServiceException.UNKNOWN_TITLE, described.getTitle());
        assertEquals("这一次的具体原因", described.getReason());
        assertTrue(described.getMessage().contains("999999"), "兜底文案里要能看出是哪个码缺失");
    }

    @Test
    @DisplayName("查不到错误码且没给原因: reason 为空, 不拼假文案")
    void unknownCodeWithoutDetailHasNoReason() {
        assertNull(ServiceException.describe(999999, null).getReason());
    }

    @Test
    @DisplayName("只传错误码构造异常: exception 不为空, 前端拿得到码")
    void exceptionAlwaysCarriesANonNullBody() {
        ServiceException e = new ServiceException(999999);
        assertNotNull(e.getException());
        assertEquals(999999, e.getException().getCode());
        assertEquals(ServiceException.UNKNOWN_TITLE, e.getException().getTitle());
    }

    @Test
    @DisplayName("命中字典: 用字典文案, detail 覆盖 reason, 且不改动全局模板")
    void knownCodeUsesDictionaryAndDoesNotMutateTemplate() {
        SysServiceException template = new SysServiceException();
        template.setCode(500004);
        template.setTitle("要更新的记录不存在");
        template.setMessage("请求指定的记录在数据库中不存在");
        template.setReason("通用原因");
        template.setSuggest("确认主键是否正确");
        ServiceException.ERROR_MAP.put(500004, template);

        ServiceException e = new ServiceException(500004, "记录 abc 不存在");
        assertEquals("要更新的记录不存在", e.getException().getTitle());
        assertEquals("请求指定的记录在数据库中不存在", e.getException().getMessage());
        assertEquals("记录 abc 不存在", e.getException().getReason());
        assertEquals("确认主键是否正确", e.getException().getSuggest());
        // 全局模板必须保持原样, 否则并发下会被某次请求的原因污染
        assertEquals("通用原因", template.getReason());
    }

    @Test
    @DisplayName("命中字典但没给 detail: 退回字典里的通用原因")
    void knownCodeWithoutDetailFallsBackToDictionaryReason() {
        SysServiceException template = new SysServiceException();
        template.setCode(500005);
        template.setTitle("缺少更新范围标识");
        template.setReason("字典里的通用原因");
        ServiceException.ERROR_MAP.put(500005, template);

        assertEquals("字典里的通用原因", new ServiceException(500005).getException().getReason());
    }

    @Test
    @DisplayName("兜底保留码是 500000")
    void fallbackCodeIsReserved() {
        assertEquals(500000, ServiceException.UNKNOWN_CODE);
    }
}