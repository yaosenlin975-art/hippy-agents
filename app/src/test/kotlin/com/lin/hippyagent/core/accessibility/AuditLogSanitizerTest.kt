package com.lin.hippyagent.core.accessibility

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 审计日志脱敏回归：敏感输入不得以原文进入 logcat / 日志文件。
 */
class AuditLogSanitizerTest {

    @Test
    fun `手机号被替换`() {
        assertEquals("联系 [PHONE] 处理", AuditLogSanitizer.sanitize("联系 13800138000 处理"))
    }

    @Test
    fun `身份证被替换`() {
        assertEquals("[IDCARD]", AuditLogSanitizer.sanitize("11010119900307123X"))
    }

    @Test
    fun `银行卡被替换`() {
        assertEquals("[BANKCARD]", AuditLogSanitizer.sanitize("6222021234567890"))
    }

    @Test
    fun `邮箱被替换`() {
        assertEquals("发往 [EMAIL]", AuditLogSanitizer.sanitize("发往 user.name+x@example.com"))
    }

    @Test
    fun `超长字段被截断到上限`() {
        val long = "a".repeat(AuditLogSanitizer.MAX_FIELD_LENGTH + 50)
        val masked = AuditLogSanitizer.sanitize(long)!!
        assertEquals(AuditLogSanitizer.MAX_FIELD_LENGTH + 1, masked.length)
        assertTrue(masked.endsWith("…"))
    }

    @Test
    fun `普通文本保持不变`() {
        assertEquals("点击 登录 按钮", AuditLogSanitizer.sanitize("点击 登录 按钮"))
    }

    @Test
    fun `空值与空串原样返回`() {
        assertNull(AuditLogSanitizer.sanitize(null))
        assertEquals("", AuditLogSanitizer.sanitize(""))
    }
}
