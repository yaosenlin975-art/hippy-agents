package com.lin.hippyagent.core.context

import com.lin.hippyagent.core.model.ModelCallResponse
import com.lin.hippyagent.core.model.ModelChoice
import com.lin.hippyagent.core.model.ModelMessage
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ContextOverflowRecoveryTest {

    private val overflow = RuntimeException("maximum context length exceeded")

    private fun msg(role: String, content: String) = ModelMessage(role = role, content = content)

    private fun okResponse() = ModelCallResponse(
        id = "resp-ok",
        choices = listOf(ModelChoice(index = 0, message = msg("assistant", "ok")))
    )

    private fun recovery(
        compact: suspend () -> List<ModelMessage>?,
        truncate: (List<ModelMessage>, Int) -> List<ModelMessage> = { messages, _ -> messages }
    ) = ContextOverflowRecovery(
        maxAttempts = 3,
        stuckStrikes = 2,
        backoffBaseMs = 0L,
        backoffCapMs = 0L,
        estimateTokens = { messages -> messages.sumOf { it.content.length } },
        compact = compact,
        truncate = truncate
    )

    @Test
    fun firstOverflow_compactOnceThenSucceeds() = runTest {
        var compactCalls = 0
        var calls = 0

        val result = recovery(compact = {
            compactCalls++
            listOf(msg("user", "short"))
        }).recover(
            messages = listOf(msg("user", "x".repeat(4000))),
            budgetTokens = 100,
            maxTokens = 1000,
            isContextOverflow = { it === overflow },
            call = {
                calls++
                okResponse()
            }
        )

        assertEquals("ok", result.choices.first().message.content)
        assertEquals(1, compactCalls)
        assertEquals(1, calls)
    }

    @Test
    fun twoCompactionsStillOverBudget_throwsStuckWithoutSendingOversized() = runTest {
        var compactCalls = 0
        var calls = 0

        try {
            recovery(compact = {
                compactCalls++
                listOf(msg("user", "x".repeat(4000)))
            }).recover(
                messages = listOf(msg("user", "x".repeat(4000))),
                budgetTokens = 100,
                maxTokens = 1000,
                isContextOverflow = { it === overflow },
                call = {
                    calls++
                    okResponse()
                }
            )
            fail("应判定 stuck")
        } catch (e: ContextCompactionStuckException) {
            assertEquals(2, e.compactionAttempts)
            assertEquals(100, e.thresholdTokens)
            assertEquals(1000, e.maxTokens)
            assertTrue(e.usageRatio > 1f)
        }

        assertEquals(2, compactCalls)
        // 压缩后仍超预算：不得把原样请求发出去
        assertEquals(0, calls)
    }

    @Test
    fun compactionThrows_fallsBackToMechanicalTruncation() = runTest {
        var calls = 0
        var received: List<ModelMessage>? = null

        val result = recovery(
            compact = { throw IllegalStateException("summary model down") },
            truncate = { _, _ -> listOf(msg("user", "trimmed")) }
        ).recover(
            messages = listOf(msg("user", "x".repeat(4000))),
            budgetTokens = 100,
            maxTokens = 1000,
            isContextOverflow = { it === overflow },
            call = { messages ->
                calls++
                received = messages
                okResponse()
            }
        )

        assertEquals("ok", result.choices.first().message.content)
        assertEquals(1, calls)
        assertEquals("trimmed", received?.single()?.content)
    }

    @Test
    fun overBudgetAfterCompaction_sendsTruncatedMessages() = runTest {
        var received: List<ModelMessage>? = null

        recovery(
            compact = { listOf(msg("user", "x".repeat(4000))) },
            truncate = { _, _ -> listOf(msg("user", "fits")) }
        ).recover(
            messages = listOf(msg("user", "original")),
            budgetTokens = 100,
            maxTokens = 1000,
            isContextOverflow = { it === overflow },
            call = { messages ->
                received = messages
                okResponse()
            }
        )

        assertEquals("fits", received?.single()?.content)
        assertFalse(received.orEmpty().any { it.content.length > 100 })
    }

    @Test
    fun retryIsBoundedByMaxAttempts() = runTest {
        var compactCalls = 0
        var calls = 0

        try {
            recovery(compact = {
                compactCalls++
                listOf(msg("user", "ok"))
            }).recover(
                messages = listOf(msg("user", "start")),
                budgetTokens = 100,
                maxTokens = 1000,
                isContextOverflow = { it === overflow },
                call = {
                    calls++
                    throw overflow
                }
            )
            fail("应在上限处停止")
        } catch (e: ContextCompactionStuckException) {
            assertEquals(3, e.compactionAttempts)
        }

        assertEquals(3, compactCalls)
        assertEquals(3, calls)
    }
}

class ContextManagerShrinkTest {

    private fun msg(role: String, content: String) = ModelMessage(role = role, content = content)

    @Test
    fun shrink_truncatesOversizedToolResultAndKeepsSystemAndLastMessage() {
        val manager = ContextManager()
        val messages = listOf(
            msg("system", "s".repeat(800)),
            msg("tool", "t".repeat(200_000)),
            msg("user", "u".repeat(1000))
        )

        val shrunk = manager.shrinkModelMessagesToBudget(messages, budgetTokens = 1000)

        assertEquals("system", shrunk.first().role)
        assertEquals("user", shrunk.last().role)
        assertEquals(1000, shrunk.last().content.length)
        val tool = shrunk.first { it.role == "tool" }
        assertTrue(tool.content.length < 200_000)
        assertTrue(tool.content.contains("已省略"))
        assertTrue(manager.estimateModelMessages(shrunk) <= 1000)
    }

    @Test
    fun shrink_dropsOldestMessagesBeforeTouchingLastMessage() {
        val manager = ContextManager()
        val last = msg("user", "latest")
        val messages = listOf(
            msg("system", "sys"),
            msg("user", "old-".repeat(300)),
            msg("assistant", "old-answer"),
            last
        )

        val shrunk = manager.shrinkModelMessagesToBudget(messages, budgetTokens = 30)

        assertEquals("system", shrunk.first().role)
        assertEquals(last, shrunk.last())
        assertTrue(shrunk.size < messages.size)
    }
}
