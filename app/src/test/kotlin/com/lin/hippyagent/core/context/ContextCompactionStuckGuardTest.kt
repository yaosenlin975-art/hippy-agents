package com.lin.hippyagent.core.context

import com.lin.hippyagent.core.agent.session.MessageRole
import com.lin.hippyagent.core.agent.session.SessionMessage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class ContextCompactionStuckGuardTest {

    private fun messages(count: Int, content: String): List<SessionMessage> =
        (0 until count).map { index ->
            SessionMessage(
                id = "m$index",
                sessionId = "s1",
                role = if (index % 2 == 0) MessageRole.USER else MessageRole.ASSISTANT,
                content = content,
                timestamp = Instant.now()
            )
        }

    private val oversized = "中".repeat(200)
    private val window = 1_000

    @Test
    fun `first overflow check requests compaction and is not stuck`() = runBlocking {
        val manager = ContextManager()
        val result = manager.checkContext(messages(20, oversized), modelContextWindow = window)

        assertTrue("首次超阈值应触发压缩", result.needsCompression)
        assertFalse(result.compactStuck)
        assertFalse(manager.isCompactStuck)
    }

    @Test
    fun `second consecutive overflow check skips compaction and flags stuck`() = runBlocking {
        val manager = ContextManager()
        val data = messages(20, oversized)

        val first = manager.checkContext(data, modelContextWindow = window)
        assertTrue(first.needsCompression)

        val second = manager.checkContext(data, modelContextWindow = window)
        assertFalse("压缩无效果时不应再次压缩", second.needsCompression)
        assertTrue("应标记压缩卡死", second.compactStuck)
        assertTrue(manager.isCompactStuck)
        assertTrue("卡死时全部消息交回调用方做机械截断", second.messagesToCompress.isEmpty())
        assertEquals(second.prunedMessages.size, second.messagesToKeep.size)

        val third = manager.checkContext(data, modelContextWindow = window)
        assertFalse("卡死状态应保持，不反复压缩", third.needsCompression)
        assertTrue(third.compactStuck)
    }

    @Test
    fun `compaction resumes after messages drop below threshold`() = runBlocking {
        val manager = ContextManager()
        val data = messages(20, oversized)
        manager.checkContext(data, modelContextWindow = window)
        manager.checkContext(data, modelContextWindow = window)
        assertTrue(manager.isCompactStuck)

        val small = manager.checkContext(messages(2, "hi"), modelContextWindow = window)
        assertFalse(small.needsCompression)
        assertFalse("回到阈值下应解除卡死", manager.isCompactStuck)

        val again = manager.checkContext(data, modelContextWindow = window)
        assertTrue("解除后再次超阈值应恢复压缩", again.needsCompression)
        assertFalse(again.compactStuck)
    }

    @Test
    fun `under threshold never marks stuck`() = runBlocking {
        val manager = ContextManager()

        repeat(3) {
            val result = manager.checkContext(messages(2, "hi"), modelContextWindow = window)
            assertFalse(result.needsCompression)
            assertFalse(result.compactStuck)
        }
        assertFalse(manager.isCompactStuck)
    }
}
