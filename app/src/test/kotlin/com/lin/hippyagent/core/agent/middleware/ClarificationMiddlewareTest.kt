package com.lin.hippyagent.core.agent.middleware

import com.lin.hippyagent.core.model.FunctionInfo
import com.lin.hippyagent.core.model.ModelMessage
import com.lin.hippyagent.core.model.ToolCallInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 澄清请求拦截（路线图 #8）。
 *
 * 覆盖：ask 工具调用被转成 Respond、参数解析（含 options 数组）、
 * 非法 JSON 与非 ask 调用原样放行、clearPending 生效。
 */
class ClarificationMiddlewareTest {

    private fun context() = MiddlewareContext(
        sessionId = "s1",
        agentId = "a1",
        messages = mutableListOf(ModelMessage(role = "user", content = "hi"))
    )

    private fun askCall(arguments: String) = ToolCallInfo(
        id = "call_ask",
        function = FunctionInfo(name = "ask", arguments = arguments)
    )

    @Test
    fun `ask 调用转成 Respond 并记录待澄清请求`() {
        val middleware = ClarificationMiddleware()
        val response = ModelResponse(
            content = "",
            toolCalls = listOf(
                askCall("""{"question":"选哪个方案？","clarification_type":"choice","context":"两个方案等价","options":"[\"A\",\"B\"]"}""")
            )
        )

        val result = middleware.afterModel(context(), response)

        assertEquals(MiddlewareResult.Respond("选哪个方案？"), result)
        val pending = middleware.pendingClarification
        assertEquals("choice", pending?.type)
        assertEquals("选哪个方案？", pending?.question)
        assertEquals("两个方案等价", pending?.context)
        assertEquals(listOf("A", "B"), pending?.options)
    }

    @Test
    fun `缺少可选字段时使用默认值`() {
        val middleware = ClarificationMiddleware()
        val response = ModelResponse(content = "", toolCalls = listOf(askCall("""{"question":"继续？"}""")))

        middleware.afterModel(context(), response)

        assertEquals("missing_info", middleware.pendingClarification?.type)
        assertEquals("", middleware.pendingClarification?.context)
        assertTrue(middleware.pendingClarification?.options.isNullOrEmpty())
    }

    @Test
    fun `非法 JSON 或非 ask 调用不拦截`() {
        val middleware = ClarificationMiddleware()

        assertEquals(
            MiddlewareResult.Continue,
            middleware.afterModel(context(), ModelResponse(content = "", toolCalls = listOf(askCall("not json"))))
        )
        assertNull(middleware.pendingClarification)

        val otherCall = ToolCallInfo(id = "call_x", function = FunctionInfo(name = "shell", arguments = "{}"))
        assertEquals(
            MiddlewareResult.Continue,
            middleware.afterModel(context(), ModelResponse(content = "", toolCalls = listOf(otherCall)))
        )
        assertNull(middleware.pendingClarification)
    }

    @Test
    fun `无 toolCalls 直接放行且 clearPending 可清空`() {
        val middleware = ClarificationMiddleware()
        assertEquals(
            MiddlewareResult.Continue,
            middleware.afterModel(context(), ModelResponse(content = "plain"))
        )

        middleware.afterModel(
            context(),
            ModelResponse(content = "", toolCalls = listOf(askCall("""{"question":"q"}""")))
        )
        assertTrue(middleware.pendingClarification != null)

        middleware.clearPending()
        assertNull(middleware.pendingClarification)
    }
}
