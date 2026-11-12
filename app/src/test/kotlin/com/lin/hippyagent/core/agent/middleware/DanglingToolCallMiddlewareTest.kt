package com.lin.hippyagent.core.agent.middleware

import com.lin.hippyagent.core.model.FunctionInfo
import com.lin.hippyagent.core.model.ModelMessage
import com.lin.hippyagent.core.model.ToolCallInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 悬空工具调用修补（路线图 #8）。
 *
 * 覆盖：合成 tool 消息插入位置、只裁剪悬空 id、无悬空时 Continue、
 * afterAgent 重置 handled 状态。
 */
class DanglingToolCallMiddlewareTest {

    private fun assistant(vararg toolIds: String, content: String = ""): ModelMessage = ModelMessage(
        role = "assistant",
        content = content,
        toolCalls = toolIds.map { id ->
            ToolCallInfo(id = id, function = FunctionInfo(name = "shell", arguments = "{}"))
        }
    )

    private fun tool(id: String, content: String = "ok") =
        ModelMessage(role = "tool", content = content, toolCallId = id)

    private fun context(vararg messages: ModelMessage) = MiddlewareContext(
        sessionId = "s1",
        agentId = "a1",
        messages = messages.toMutableList()
    )

    @Test
    fun `无悬空调用时返回 Continue 且不改消息`() {
        val ctx = context(
            ModelMessage(role = "user", content = "hi"),
            assistant("call_1"),
            tool("call_1")
        )

        val result = DanglingToolCallMiddleware().beforeModel(ctx)

        assertEquals(MiddlewareResult.Continue, result)
        assertEquals(3, ctx.messages.size)
    }

    @Test
    fun `悬空调用插入合成 tool 消息并移除空 assistant`() {
        val ctx = context(
            ModelMessage(role = "user", content = "hi"),
            assistant("call_1")
        )

        val result = DanglingToolCallMiddleware().beforeModel(ctx)

        assertTrue(result is MiddlewareResult.Modify)
        assertEquals(listOf("user", "tool"), ctx.messages.map { it.role })
        assertEquals("call_1", ctx.messages.last().toolCallId)
        assertTrue(ctx.messages.last().content.contains("interrupted"))
    }

    @Test
    fun `只裁剪悬空 id 保留已响应的 tool call`() {
        val ctx = context(
            ModelMessage(role = "user", content = "hi"),
            assistant("call_a", "call_b", content = "thinking"),
            tool("call_b")
        )

        DanglingToolCallMiddleware().beforeModel(ctx)

        val assistantMsg = ctx.messages.first { it.role == "assistant" }
        assertEquals(listOf("call_b"), assistantMsg.toolCalls?.map { it.id })
        assertEquals(listOf("call_a", "call_b"), ctx.messages.filter { it.role == "tool" }.map { it.toolCallId })
    }

    @Test
    fun `afterAgent 重置后同一悬空 id 重新按新问题处理`() {
        val middleware = DanglingToolCallMiddleware()

        val first = context(assistant("call_x"))
        middleware.beforeModel(first)
        assertTrue("首次应插入合成 tool 消息", first.messages.any { it.role == "tool" })

        // 未重置：同一 id 视为重复悬空，只裁剪不补消息（空 assistant 也被移除）
        val repeat = context(assistant("call_x"))
        middleware.beforeModel(repeat)
        assertTrue("重复悬空不应再插入合成消息", repeat.messages.none { it.role == "tool" })
        assertTrue("空 assistant 应被移除", repeat.messages.isEmpty())

        // 重置后：同一 id 重新按新问题处理
        middleware.afterAgent(repeat)
        val afterReset = context(assistant("call_x"))
        middleware.beforeModel(afterReset)
        assertTrue("afterAgent 后应重新插入合成消息", afterReset.messages.any { it.role == "tool" })
    }
}
