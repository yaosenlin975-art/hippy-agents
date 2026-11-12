package com.lin.hippyagent.core.agent.middleware

import com.lin.hippyagent.core.model.ModelMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 中间件链执行语义（路线图 #8）。
 *
 * 覆盖：priority 排序、Modify 替换消息、Respond/AbortTurn/HardAbort 短路、
 * beforeModel 异常透传、afterAgent 异常吞掉但不中断后续中间件。
 */
class MiddlewareChainTest {

    private class RecordingMiddleware(
        override val priority: Int,
        override val name: String,
        private val onBefore: (MiddlewareContext) -> MiddlewareResult = { MiddlewareResult.Continue },
        private val onAfter: (MiddlewareContext, ModelResponse) -> MiddlewareResult = { _, _ -> MiddlewareResult.Continue },
        private val onAfterAgent: (MiddlewareContext) -> Unit = {}
    ) : AgentMiddleware {
        val calls = mutableListOf<String>()

        override fun beforeModel(context: MiddlewareContext): MiddlewareResult {
            calls += "before"
            return onBefore(context)
        }

        override fun afterModel(context: MiddlewareContext, response: ModelResponse): MiddlewareResult {
            calls += "after"
            return onAfter(context, response)
        }

        override fun afterAgent(context: MiddlewareContext) {
            calls += "afterAgent"
            onAfterAgent(context)
        }
    }

    private fun context(vararg contents: String) = MiddlewareContext(
        sessionId = "s1",
        agentId = "a1",
        messages = contents.map { ModelMessage(role = "user", content = it) }.toMutableList()
    )

    @Test
    fun `按 priority 升序执行`() {
        val order = mutableListOf<String>()
        val chain = MiddlewareChain(
            listOf(
                RecordingMiddleware(30, "third", onBefore = { order += "third"; MiddlewareResult.Continue }),
                RecordingMiddleware(10, "first", onBefore = { order += "first"; MiddlewareResult.Continue }),
                RecordingMiddleware(20, "second", onBefore = { order += "second"; MiddlewareResult.Continue })
            )
        )

        chain.runBeforeModel(context("hi"))

        assertEquals(listOf("first", "second", "third"), order)
        assertEquals(listOf("first", "second", "third"), chain.getAllMiddlewares().map { it.name })
    }

    @Test
    fun `Modify 替换上下文消息且后续中间件继续执行`() {
        val replacement = listOf(ModelMessage(role = "user", content = "rewritten"))
        val afterModify = RecordingMiddleware(20, "after_modify")
        val chain = MiddlewareChain(
            listOf(
                RecordingMiddleware(10, "rewrite", onBefore = { MiddlewareResult.Modify(replacement) }),
                afterModify
            )
        )

        val ctx = context("origin")
        val result = chain.runBeforeModel(ctx)

        assertTrue(result is MiddlewareResult.Continue)
        assertEquals(replacement, ctx.messages)
        assertEquals(listOf("before"), afterModify.calls)
    }

    @Test
    fun `Respond 短路后续中间件`() {
        val later = RecordingMiddleware(20, "later")
        val chain = MiddlewareChain(
            listOf(
                RecordingMiddleware(10, "responder", onBefore = { MiddlewareResult.Respond("need answer") }),
                later
            )
        )

        val result = chain.runBeforeModel(context("hi"))

        assertEquals(MiddlewareResult.Respond("need answer"), result)
        assertTrue(later.calls.isEmpty())
    }

    @Test
    fun `AbortTurn 与 HardAbort 均短路`() {
        val later = RecordingMiddleware(20, "later")
        val abortChain = MiddlewareChain(
            listOf(
                RecordingMiddleware(10, "aborter", onBefore = { MiddlewareResult.AbortTurn("stop") }),
                later
            )
        )
        assertEquals(MiddlewareResult.AbortTurn("stop"), abortChain.runBeforeModel(context("hi")))
        assertTrue(later.calls.isEmpty())

        val hardChain = MiddlewareChain(
            listOf(
                RecordingMiddleware(10, "hard", onBefore = { MiddlewareResult.HardAbort }),
                RecordingMiddleware(20, "later2")
            )
        )
        assertEquals(MiddlewareResult.HardAbort, hardChain.runBeforeModel(context("hi")))
    }

    @Test
    fun `afterModel 的 Modify 不替换消息但仍继续执行`() {
        val later = RecordingMiddleware(20, "later")
        val chain = MiddlewareChain(
            listOf(
                RecordingMiddleware(
                    10,
                    "modifier",
                    onAfter = { _, _ -> MiddlewareResult.Modify(listOf(ModelMessage("user", "ignored"))) }
                ),
                later
            )
        )
        val ctx = context("origin")

        val result = chain.runAfterModel(ctx, ModelResponse(content = "ok"))

        assertEquals(MiddlewareResult.Continue, result)
        assertEquals(listOf("origin"), ctx.messages.map { it.content })
        assertEquals(listOf("after"), later.calls)
    }

    @Test
    fun `beforeModel 异常直接透传`() {
        val chain = MiddlewareChain(
            listOf(
                RecordingMiddleware(10, "boom", onBefore = { throw IllegalStateException("boom") })
            )
        )

        val error = runCatching { chain.runBeforeModel(context("hi")) }.exceptionOrNull()

        assertTrue("异常应透传给调用方", error is IllegalStateException)
    }

    @Test
    fun `afterAgent 吞掉异常且不中断后续中间件`() {
        val later = RecordingMiddleware(20, "later")
        val chain = MiddlewareChain(
            listOf(
                RecordingMiddleware(10, "boom", onAfterAgent = { throw IllegalStateException("boom") }),
                later
            )
        )

        val error = runCatching { chain.runAfterAgent(context("hi")) }.exceptionOrNull()

        assertEquals(null, error)
        assertEquals(listOf("afterAgent"), later.calls)
    }
}
