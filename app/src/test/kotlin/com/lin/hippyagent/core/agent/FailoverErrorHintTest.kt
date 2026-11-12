package com.lin.hippyagent.core.agent

import com.lin.hippyagent.core.model.FailoverError
import com.lin.hippyagent.core.model.FailoverReason
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class FailoverErrorHintTest {

    @Test
    fun `auth failure gains actionable hint while keeping reason`() {
        val error = FailoverError("401 Unauthorized", reason = FailoverReason.AUTH_FAILED)

        val hinted = error.withUserHint()

        assertTrue("应追加提示行", hinted.message.orEmpty().contains("提示："))
        assertTrue("应提示检查凭据", hinted.message.orEmpty().contains("API Key"))
        assertTrue("保留原始错误文本", hinted.message.orEmpty().startsWith("401 Unauthorized"))
        assertTrue("reason 不变", hinted.reason == FailoverReason.AUTH_FAILED)
        assertSame("原始异常保留在 cause 链", error, hinted.cause)
    }

    @Test
    fun `login expiry gets re-login guidance`() {
        val hinted = FailoverError("invalid_grant: token expired", reason = FailoverReason.AUTH_FAILED).withUserHint()
        assertTrue(hinted.message.orEmpty().contains("重新登录"))
    }

    @Test
    fun `unclassified error is returned unchanged`() {
        val error = FailoverError("model returned malformed json", reason = FailoverReason.UNKNOWN)
        assertSame("分类不到时不应包装", error, error.withUserHint())
        assertNull(error.cause)
    }
}
