package com.lin.hippyagent.core.eval

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 卡 5a551a31：Provider 脚本化回放评测。
 *
 * 回放只走 ScriptedReplayProvider（实现 ModelClient 但从不发网络请求），
 * 断言同一脚本两次回放的 ReplayRunResult 逐字段一致。
 */
class ScriptedReplayEvaluationTest {

    private fun sampleScript(name: String = "todo-digest") = ReplayScript(
        name = name,
        userMessage = "整理一下今天的待办",
        steps = listOf(
            toolStep(
                call(
                    tool = "list_todos",
                    input = mapOf("limit" to 2, "includeDone" to false),
                    result = "[\"买菜\",\"回邮件\"]"
                )
            ),
            textStep("你今天有 2 项待办：买菜、回邮件")
        )
    )

    @Test
    fun `同一脚本两次回放结果逐字段一致`() = runTest {
        val first = ScriptedReplayEvaluator(sampleScript()).run()
        val second = ScriptedReplayEvaluator(sampleScript()).run()

        assertEquals(first, second)
        assertEquals(
            listOf("user", "assistant", "tool", "assistant"),
            first.transcript.map { it.role }
        )
        assertEquals(listOf("list_todos"), first.toolInvocations.map { it.tool })
        assertTrue(first.toolInvocations.single().fromRecording)
        assertEquals("[\"买菜\",\"回邮件\"]", first.toolInvocations.single().result)
        assertEquals("你今天有 2 项待办：买菜、回邮件", first.finalText)
        assertEquals(2, first.rounds)
        assertEquals(ReplayUsage(promptTokens = 24, completionTokens = 16, totalTokens = 40), first.usage)
    }

    @Test
    fun `参数 Map 键序不同但回放参数 JSON 一致`() = runTest {
        fun scriptWith(input: Map<String, Any?>) = ReplayScript(
            name = "args-order",
            userMessage = "go",
            steps = listOf(
                toolStep(call(tool = "noop", input = input, result = "ok")),
                textStep("done")
            )
        )

        val first = ScriptedReplayEvaluator(scriptWith(linkedMapOf("b" to 1, "a" to 2))).run()
        val second = ScriptedReplayEvaluator(scriptWith(linkedMapOf("a" to 2, "b" to 1))).run()

        assertEquals("{\"a\":2,\"b\":1}", first.toolInvocations.single().arguments)
        assertEquals(first.toolInvocations.single().arguments, second.toolInvocations.single().arguments)
        assertEquals(first, second)
    }

    @Test
    fun `未录制结果时回交给 ReplayToolInvoker 且结果进入轨迹`() = runTest {
        val script = ReplayScript(
            name = "live-tool",
            userMessage = "算一下",
            steps = listOf(
                toolStep(call(tool = "calc", input = mapOf("expr" to "1+1"))),
                textStep("结果是 2")
            )
        )
        var invoked = 0

        val result = ScriptedReplayEvaluator(
            script = script,
            toolInvoker = { tool, _ ->
                invoked++
                if (tool == "calc") "2" else "unknown"
            }
        ).run()

        assertEquals(1, invoked)
        assertFalse(result.toolInvocations.single().fromRecording)
        assertEquals("2", result.toolInvocations.single().result)
        assertEquals("结果是 2", result.finalText)
    }

    @Test
    fun `录制结果缺失且没有执行器时明确失败`() = runTest {
        val script = ReplayScript(
            name = "missing-recording",
            userMessage = "x",
            steps = listOf(toolStep(call(tool = "calc")))
        )

        val error = runCatching { ScriptedReplayEvaluator(script).run() }.exceptionOrNull()

        assertTrue(error is IllegalStateException)
        assertTrue(error!!.message!!.contains("缺少录制结果"))
    }

    @Test
    fun `脚本耗尽时抛出 ReplayScriptExhaustedException`() = runTest {
        val script = ReplayScript(
            name = "short-script",
            userMessage = "x",
            steps = listOf(toolStep(call(tool = "calc", input = mapOf("expr" to "1+1"), result = "2")))
        )

        val error = runCatching { ScriptedReplayEvaluator(script).run() }.exceptionOrNull()

        assertTrue(error is ReplayScriptExhaustedException)
    }
}
