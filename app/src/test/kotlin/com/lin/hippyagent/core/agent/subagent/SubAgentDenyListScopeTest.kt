package com.lin.hippyagent.core.agent.subagent

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference

/**
 * 子代理作用域 deny list：进入时叠加子代理禁用工具，退出时按快照逐项还原。
 */
class SubAgentDenyListScopeTest {

    @Test
    fun run_scopesDenyList_thenRestoresParentExactly() = runBlocking {
        val base = listOf("profile_tool_a", "profile_tool_b")
        val current = AtomicReference(base)

        SubAgentDenyListScope.run("agent-1", { current.get() }, { current.set(it) }) {
            val scoped = current.get()
            assertTrue("必须保留 profile 显式禁用的工具", scoped.containsAll(base))
            assertTrue(
                "子代理窗口必须叠加禁用工具",
                scoped.containsAll(SubAgentOrchestrator.SUBAGENT_DISABLED_TOOLS)
            )
        }

        assertEquals("子代理结束后父 Agent deny list 必须与开始前逐项一致", base, current.get())
    }

    @Test
    fun run_failureInsideBlock_stillRestoresSnapshot() = runBlocking {
        val base = listOf("profile_only")
        val current = AtomicReference(base)

        val outcome = runCatching {
            SubAgentDenyListScope.run("agent-2", { current.get() }, { current.set(it) }) {
                throw IllegalStateException("boom")
            }
        }

        assertTrue(outcome.isFailure)
        assertEquals(base, current.get())
    }

    @Test
    fun run_concurrentTenSubAgents_restoreBaseWithoutLeak() = runBlocking {
        val base = listOf("profile_only")
        val current = AtomicReference(base)
        val observed = CopyOnWriteArrayList<List<String>>()

        (1..10).map { index ->
            async(Dispatchers.Default) {
                SubAgentDenyListScope.run("agent-3", { current.get() }, { current.set(it) }) {
                    observed += current.get()
                    delay(20)
                    "done-$index"
                }
            }
        }.awaitAll()

        assertEquals(base, current.get())
        assertEquals(10, observed.size)
        assertTrue(
            observed.all { scoped -> scoped.containsAll(SubAgentOrchestrator.SUBAGENT_DISABLED_TOOLS) }
        )
    }
}
