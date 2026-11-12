package com.lin.hippyagent.core.agent.middleware

import com.lin.hippyagent.core.model.FunctionInfo
import com.lin.hippyagent.core.model.ModelMessage
import com.lin.hippyagent.core.model.ToolCallInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 历史 tool_use/tool_result 配对修复与污染字符剥离。
 *
 * 覆盖 4 类坏历史：orphan 结果、displaced 结果、缺失结果、重复结果；
 * 另覆盖污染字符剥离与修复幂等。
 */
class HistorySanitizerMiddlewareTest {

    private val middleware = HistorySanitizerMiddleware()

    private fun assistant(vararg toolIds: String, content: String = "") = ModelMessage(
        role = "assistant",
        content = content,
        toolCalls = toolIds.map { id ->
            ToolCallInfo(id = id, function = FunctionInfo(name = "shell", arguments = "{}"))
        }
    )

    private fun tool(id: String, content: String = "ok") =
        ModelMessage(role = "tool", content = content, toolCallId = id)

    private fun user(content: String) = ModelMessage(role = "user", content = content)

    private fun sanitize(vararg messages: ModelMessage): MutableList<ModelMessage> {
        val list = messages.toMutableList()
        middleware.sanitize(list)
        return list
    }

    /** 配对不变式：每个 tool 结果都紧跟在其 tool_call 之后、按调用顺序、无孤儿、无缺失。 */
    private fun assertPairingInvariant(messages: List<ModelMessage>) {
        val pending = ArrayDeque<String>()
        for (msg in messages) {
            if (msg.role == "tool") {
                assertTrue("孤儿 tool 结果: ${msg.toolCallId}", pending.isNotEmpty())
                assertEquals("tool 结果顺序", pending.removeFirst(), msg.toolCallId)
            } else {
                assertTrue("缺少 tool 结果: $pending", pending.isEmpty())
                if (msg.role == "assistant") {
                    msg.toolCalls?.forEach { pending.addLast(it.id) }
                }
            }
        }
        assertTrue("末尾缺少 tool 结果: $pending", pending.isEmpty())
    }

    @Test
    fun `orphan 结果被丢弃`() {
        val out = sanitize(user("hi"), tool("orphan_1"), user("again"))

        assertEquals(listOf("user", "user"), out.map { it.role })
        assertPairingInvariant(out)
    }

    @Test
    fun `displaced 结果回填到对应 assistant 之后`() {
        val out = sanitize(user("go"), assistant("call_1"), user("interrupt"), tool("call_1"))

        assertEquals(listOf("user", "assistant", "tool", "user"), out.map { it.role })
        assertEquals("call_1", out[2].toolCallId)
        assertPairingInvariant(out)
    }

    @Test
    fun `缺失结果插入 synthetic error 且保持调用顺序`() {
        val out = sanitize(user("go"), assistant("call_a", "call_b"), tool("call_a"))

        assertEquals(listOf("user", "assistant", "tool", "tool"), out.map { it.role })
        assertEquals(listOf("call_a", "call_b"), out.filter { it.role == "tool" }.map { it.toolCallId })
        assertTrue("缺失项应为 synthetic error", out.last().content.contains("synthetic"))
        assertPairingInvariant(out)
    }

    @Test
    fun `重复结果只保留第一条`() {
        val out = sanitize(
            user("go"),
            assistant("call_1"),
            tool("call_1", "first"),
            tool("call_1", "second")
        )

        val results = out.filter { it.role == "tool" }
        assertEquals(1, results.size)
        assertEquals("first", results.single().content)
        assertPairingInvariant(out)
    }

    @Test
    fun `重复修复幂等`() {
        val first = sanitize(
            user("go"),
            assistant("call_a", "call_b"),
            tool("call_a"),
            user("interrupt"),
            tool("orphan_1")
        )
        val once = first.toList()

        val report = middleware.sanitize(first)

        assertFalse("二次修复不应再有改动", report.changed)
        assertEquals(once.size, first.size)
        assertEquals(once, first)
    }

    @Test
    fun `剥离控制符 thinking 标签与思考前缀`() {
        val out = sanitize(
            assistant(content = "答案是 42 <|endoftext|> 谢谢"),
            assistant(content = "⋞let me think⋟\n最终结论"),
            assistant(content = "<think>hidden</think>可见")
        )

        assertEquals("答案是 42 谢谢", out[0].content)
        assertEquals("最终结论", out[1].content)
        assertEquals("可见", out[2].content)
    }

    @Test
    fun `干净历史返回 Continue 且不改消息`() {
        val ctx = MiddlewareContext(
            sessionId = "s1",
            agentId = "a1",
            messages = mutableListOf(user("hi"), assistant("call_1"), tool("call_1"))
        )

        val result = middleware.beforeModel(ctx)

        assertEquals(MiddlewareResult.Continue, result)
        assertEquals(listOf("user", "assistant", "tool"), ctx.messages.map { it.role })
    }
}
