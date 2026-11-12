package com.lin.hippyagent.core.context

import com.lin.hippyagent.core.agent.config.RunningConfig
import com.lin.hippyagent.core.agent.session.MessageRole
import com.lin.hippyagent.core.agent.session.SessionMessage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/**
 * ContextManager 阈值边界与截断比例（路线图 #8）。
 *
 * token 估算口径：UTF-8 字节 / 4 + 每条消息 4，ASCII 下即 `chars/4 + 4`。
 */
class ContextThresholdBoundaryTest {

    private fun user(content: String) = SessionMessage(
        id = "m1",
        sessionId = "s1",
        role = MessageRole.USER,
        content = content,
        timestamp = Instant.parse("2026-11-12T00:00:00Z")
    )

    @Test
    fun `token 触发器等于阈值不压缩_超过才压缩`() = runBlocking {
        val manager = ContextManager(
            RunningConfig(),
            compactionTriggers = listOf(TokenCountTrigger(1000))
        )
        // 3984 字节 / 4 = 996，加 role 4 = 1000（等于阈值）
        assertFalse(manager.checkContext(listOf(user("a".repeat(3984))), modelContextWindow = 100_000).needsCompression)
        // 3988 字节 / 4 = 997，加 role 4 = 1001（超过阈值）
        assertTrue(manager.checkContext(listOf(user("a".repeat(3988))), modelContextWindow = 100_000).needsCompression)
    }

    @Test
    fun `内置 token 门限在等于与略小于时不压缩`() = runBlocking {
        val manager = ContextManager(RunningConfig(), compactionTriggers = emptyList())
        val window = 10_000 // 门限 0.8 × 10000 = 8000

        // 7999：31980 字节 / 4 = 7995，加 4 = 7999
        assertFalse(manager.checkContext(listOf(user("a".repeat(31_980))), modelContextWindow = window).needsCompression)
        // 8000：31984 字节 / 4 = 7996，加 4 = 8000（等于门限，不触发）
        assertFalse(manager.checkContext(listOf(user("a".repeat(31_984))), modelContextWindow = window).needsCompression)
        // 8004：32000 字节 / 4 = 8000，加 4 = 8004（超过门限）
        assertTrue(manager.checkContext(listOf(user("a".repeat(32_000))), modelContextWindow = window).needsCompression)
    }

    @Test
    fun `headAndTailTruncate 保持七三比例与上限`() {
        val content = "x".repeat(2000)

        val output = ContextManager().headAndTailTruncate(content, 1000)

        // head = 700，tail = max(1000 - 700 - 20, 200) = 280，省略 1020
        val expected = "x".repeat(700) + "\n\n...[中间 1020 字符已省略]\n\n" + "x".repeat(280)
        assertEquals(expected, output)
        // 正文保留 980 字符，加上省略标记后不超过上限 + 标记开销
        assertTrue(output.length <= 1000 + 32)
    }

    @Test
    fun `headAndTailTruncate 的 offload 路径写进省略标记`() {
        val output = ContextManager().headAndTailTruncate("y".repeat(2000), 1000, "/tmp/cache/m1.txt")

        assertTrue(output.contains("完整内容: /tmp/cache/m1.txt"))
        assertTrue(output.contains("...[中间 1020 字符已省略]"))
    }
}
