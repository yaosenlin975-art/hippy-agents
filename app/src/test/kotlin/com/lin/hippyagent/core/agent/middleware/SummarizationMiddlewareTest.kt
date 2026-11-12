package com.lin.hippyagent.core.agent.middleware

import com.lin.hippyagent.core.model.ModelMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 摘要触发标记（路线图 #8）。
 *
 * 覆盖：消息数未达阈值不标记、达到阈值标记 needs_compaction_check、始终返回 Continue。
 */
class SummarizationMiddlewareTest {

    private fun contextWith(count: Int) = MiddlewareContext(
        sessionId = "s1",
        agentId = "a1",
        messages = (1..count).map { ModelMessage(role = "user", content = "m$it") }.toMutableList()
    )

    @Test
    fun `消息数未达阈值不标记压缩检查`() {
        val ctx = contextWith(SummarizationMiddleware.MIN_MESSAGES_BEFORE_SUMMARIZATION - 1)

        val result = SummarizationMiddleware().beforeModel(ctx)

        assertEquals(MiddlewareResult.Continue, result)
        assertNull(ctx.extra["needs_compaction_check"])
    }

    @Test
    fun `消息数达到阈值标记压缩检查`() {
        val ctx = contextWith(SummarizationMiddleware.MIN_MESSAGES_BEFORE_SUMMARIZATION)

        val result = SummarizationMiddleware().beforeModel(ctx)

        assertEquals(MiddlewareResult.Continue, result)
        assertEquals(true, ctx.extra["needs_compaction_check"])
    }

    @Test
    fun `阈值常量为 20 保持既有口径`() {
        assertEquals(20, SummarizationMiddleware.MIN_MESSAGES_BEFORE_SUMMARIZATION)
        assertTrue(SummarizationMiddleware.NAME.isNotBlank())
    }
}
