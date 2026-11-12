package com.lin.hippyagent.core.security.pii

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PiiMaskerTest {

    @Test
    fun `手机号脱敏后可还原`() {
        val masker = PiiMasker()
        val masked = masker.mask("联系电话 13812345678 谢谢")

        assertEquals("联系电话 [PHONE_1] 谢谢", masked)
        assertEquals("联系电话 13812345678 谢谢", masker.unmask(masked))
    }

    @Test
    fun `身份证与邮箱按类型分配 token`() {
        val masker = PiiMasker()
        val masked = masker.mask("身份证 11010519491231002X 邮箱 alice@example.com")

        assertEquals("身份证 [IDCARD_1] 邮箱 [EMAIL_1]", masked)
        assertEquals("身份证 11010519491231002X 邮箱 alice@example.com", masker.unmask(masked))
    }

    @Test
    fun `银行卡号被脱敏且不会误判为手机号`() {
        val masker = PiiMasker()
        val masked = masker.mask("卡号 6222021234567890")

        assertEquals("卡号 [BANKCARD_1]", masked)
        assertEquals("卡号 6222021234567890", masker.unmask(masked))
    }

    @Test
    fun `同一类型多次出现计数递增且可全部还原`() {
        val masker = PiiMasker()
        val masked = masker.mask("13812345678 和 13912345678")

        assertEquals("[PHONE_1] 和 [PHONE_2]", masked)
        assertEquals("13812345678 和 13912345678", masker.unmask(masked))
    }

    @Test
    fun `非 PII 数字保持原样`() {
        val masker = PiiMasker()

        assertEquals("订单号 123456789012", masker.mask("订单号 123456789012"))
        assertEquals("短号 1381234567", masker.mask("短号 1381234567"))
        assertEquals("前导数字 2138123456789", masker.mask("前导数字 2138123456789"))
    }

    @Test
    fun `clear 后计数与映射重置`() {
        val masker = PiiMasker()
        masker.mask("13812345678")
        masker.clear()

        val masked = masker.mask("13912345678")
        assertEquals("[PHONE_1]", masked)
        assertEquals("13912345678", masker.unmask(masked))
    }

    @Test
    fun `超过 maxSize 时最旧 token 被淘汰`() {
        val masker = PiiMasker(maxSize = 2)
        val masked = masker.mask("13812345678 13912345678 13712345678")
        assertEquals("[PHONE_1] [PHONE_2] [PHONE_3]", masked)

        val restored = masker.unmask(masked)
        assertTrue(restored.startsWith("[PHONE_1]"))
        assertTrue(restored.contains("13912345678"))
        assertTrue(restored.contains("13712345678"))
    }
}
