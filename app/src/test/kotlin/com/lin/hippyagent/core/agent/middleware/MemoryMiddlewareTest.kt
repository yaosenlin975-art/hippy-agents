package com.lin.hippyagent.core.agent.middleware

import com.lin.hippyagent.core.model.ModelMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 记忆候选提取（路线图 #8）。
 *
 * 覆盖：取最后一条 assistant 消息、剔除上传类句子、500 字符截断、空内容不产出。
 */
class MemoryMiddlewareTest {

    private fun context(vararg messages: ModelMessage) = MiddlewareContext(
        sessionId = "s1",
        agentId = "a1",
        messages = messages.toMutableList()
    )

    @Test
    fun `提取最后一条 assistant 内容作为记忆候选`() {
        val ctx = context(
            ModelMessage(role = "user", content = "hi"),
            ModelMessage(role = "assistant", content = "较早的回复"),
            ModelMessage(role = "assistant", content = "最终结论：采用方案 A")
        )

        MemoryMiddleware().afterAgent(ctx)

        assertEquals("最终结论：采用方案 A", ctx.extra["memory_candidate"])
    }

    @Test
    fun `剔除上传类句子后再作为候选`() {
        val ctx = context(
            ModelMessage(role = "assistant", content = "Done. I uploaded file to storage.")
        )

        MemoryMiddleware().afterAgent(ctx)

        assertEquals("Done.", ctx.extra["memory_candidate"])
    }

    @Test
    fun `候选内容截断到 500 字符`() {
        val ctx = context(ModelMessage(role = "assistant", content = "x".repeat(1200)))

        MemoryMiddleware().afterAgent(ctx)

        assertEquals(500, (ctx.extra["memory_candidate"] as String).length)
    }

    @Test
    fun `没有 assistant 或内容为空时不产出候选`() {
        val onlyUser = context(ModelMessage(role = "user", content = "hi"))
        MemoryMiddleware().afterAgent(onlyUser)
        assertNull(onlyUser.extra["memory_candidate"])

        val blank = context(ModelMessage(role = "assistant", content = "   "))
        MemoryMiddleware().afterAgent(blank)
        assertNull(blank.extra["memory_candidate"])
    }
}
