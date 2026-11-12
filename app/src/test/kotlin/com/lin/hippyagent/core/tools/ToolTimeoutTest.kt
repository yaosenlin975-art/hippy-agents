package com.lin.hippyagent.core.tools

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolTimeoutTest {

    private class SlowTool(
        override val timeoutMs: Long,
        private val started: CompletableDeferred<Unit>,
        private val stopped: CompletableDeferred<Unit>
    ) : Tool() {
        override val definition = ToolDefinition(
            name = "slow_tool",
            description = "可控慢工具",
            parameters = emptyMap()
        )

        override suspend fun execute(arguments: Map<String, Any>): ToolResult {
            started.complete(Unit)
            try {
                delay(5_000)
            } finally {
                stopped.complete(Unit)
            }
            return ToolResult(callId = "slow", success = true, output = "done")
        }
    }

    private class FastTool : Tool() {
        override val definition = ToolDefinition(
            name = "fast_tool",
            description = "正常工具",
            parameters = emptyMap()
        )

        override suspend fun execute(arguments: Map<String, Any>): ToolResult {
            return ToolResult(callId = "fast", success = true, output = "ok")
        }
    }

    @Test
    fun `超时返回 TOOL_TIMEOUT 且底层执行真的停止`() = runTest {
        val started = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        val registry = ToolRegistry()
        registry.register(SlowTool(timeoutMs = 100, started = started, stopped = stopped))

        val result = registry.executeTool(ToolCall(toolName = "slow_tool", arguments = emptyMap(), callId = "c-1"))

        assertFalse(result.success)
        assertTrue(result.error.orEmpty().contains("TOOL_TIMEOUT"))
        assertTrue("超时后底层协程必须已经停止", stopped.isCompleted)
    }

    @Test
    fun `正常工具结果不受超时包装影响`() = runTest {
        val registry = ToolRegistry()
        registry.register(FastTool())

        val result = registry.executeTool(ToolCall(toolName = "fast_tool", arguments = emptyMap(), callId = "c-2"))

        assertTrue(result.success)
        assertEquals("ok", result.output)
    }

    @Test
    fun `外部取消传播到工具协程而不是被当成超时吞掉`() = runTest {
        val started = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        val registry = ToolRegistry()
        registry.register(SlowTool(timeoutMs = 60_000, started = started, stopped = stopped))

        val job = launch {
            registry.executeTool(ToolCall(toolName = "slow_tool", arguments = emptyMap(), callId = "c-3"))
        }
        started.await()
        job.cancelAndJoin()

        assertTrue("取消必须传播到底层工具协程", stopped.isCompleted)
        assertTrue(job.isCancelled)
    }
}
