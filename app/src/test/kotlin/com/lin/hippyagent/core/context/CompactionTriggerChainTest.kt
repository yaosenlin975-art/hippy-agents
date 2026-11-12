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
 * 压缩触发器链接线验证（路线图 #1）。
 *
 * 覆盖三件事：
 * 1. 默认构造即注册四个触发器，阈值从 token 预算派生，不再沿用 8000/40/0.75/12 的绝对值；
 * 2. 单触发器命中即可让 checkContext 判定 needsCompression；
 * 3. 全部触发器不命中且 token 未超阈值时不压缩（避免“为触发而触发”）。
 */
class CompactionTriggerChainTest {

    private fun message(
        id: Int,
        role: MessageRole,
        content: String
    ): SessionMessage = SessionMessage(
        id = "m$id",
        sessionId = "s1",
        role = role,
        content = content,
        timestamp = Instant.parse("2026-11-12T00:00:00Z")
    )

    private fun smallMessages(count: Int = 4): List<SessionMessage> =
        (1..count).map { message(it, if (it % 2 == 1) MessageRole.USER else MessageRole.ASSISTANT, "hi $it") }

    @Test
    fun `默认构造注册四个触发器`() {
        val names = ContextManager.defaultTriggers(RunningConfig()).map { it.name }
        assertEquals(
            listOf("token_count", "message_count", "context_ratio", "dialog_turn_preservation"),
            names
        )
    }

    @Test
    fun `默认触发器阈值随预算缩放而不是写成必触发`() {
        val triggers = ContextManager.defaultTriggers(RunningConfig()).associateBy { it.name }

        // token：默认预算 131072 × 0.8 ≈ 104857；旧的 8000 阈值会在 9000 就触发
        val token = triggers.getValue("token_count")
        assertFalse(token.shouldCompact(CompactionContext(9_000, 131_072, 4, 2)))
        assertFalse(token.shouldCompact(CompactionContext(100_000, 131_072, 4, 2)))
        assertTrue(token.shouldCompact(CompactionContext(105_000, 131_072, 4, 2)))

        // 消息数：默认为 max(40, 104857/512) = 204；旧的 40 阈值会在 40 条就触发
        val messages = triggers.getValue("message_count")
        assertFalse(messages.shouldCompact(CompactionContext(10_000, 131_072, 40, 8)))
        assertFalse(messages.shouldCompact(CompactionContext(10_000, 131_072, 204, 8)))
        assertTrue(messages.shouldCompact(CompactionContext(10_000, 131_072, 205, 8)))

        // 占比：与 compactThresholdRatio 对齐为 0.8，旧的 0.75 会在 75%~80% 之间提前触发
        val ratio = triggers.getValue("context_ratio")
        assertFalse(ratio.shouldCompact(CompactionContext(103_000, 131_072, 4, 2))) // 78.6%
        assertTrue(ratio.shouldCompact(CompactionContext(106_000, 131_072, 4, 2)))  // 80.9%

        // 对话轮次：默认为 max(12, 104857/4096) = 25 轮且工具日志膨胀 > 4 倍
        val turns = triggers.getValue("dialog_turn_preservation")
        assertFalse(turns.shouldCompact(CompactionContext(10_000, 131_072, 60, 12)))
        assertFalse(turns.shouldCompact(CompactionContext(10_000, 131_072, 100, 25)))
        assertTrue(turns.shouldCompact(CompactionContext(10_000, 131_072, 101, 25)))
    }

    @Test
    fun `单触发器命中即判定需要压缩`() = runBlocking {
        val manager = ContextManager(
            RunningConfig(),
            compactionTriggers = listOf(MessageCountTrigger(2))
        )
        val result = manager.checkContext(smallMessages(4))

        assertTrue("消息数触发器命中时 needsCompression 应为 true", result.needsCompression)
    }

    @Test
    fun `全部触发器不命中且 token 未超阈值时不压缩`() = runBlocking {
        val manager = ContextManager(
            RunningConfig(),
            compactionTriggers = listOf(
                TokenCountTrigger(Int.MAX_VALUE),
                MessageCountTrigger(Int.MAX_VALUE),
                ContextRatioTrigger(2.0f),
                DialogTurnPreservationTrigger(Int.MAX_VALUE)
            )
        )
        val result = manager.checkContext(smallMessages(4))

        assertFalse(result.needsCompression)
        assertTrue(result.messagesToCompress.isEmpty())
    }

    @Test
    fun `显式传空链仍可关闭触发器维度`() = runBlocking {
        val manager = ContextManager(RunningConfig(), compactionTriggers = emptyList())
        val result = manager.checkContext(smallMessages(4))

        assertFalse(result.needsCompression)
    }

    @Test
    fun `模型窗口小于配置预算时占比触发器以 profile 为准`() {
        val ratio = ContextManager.defaultTriggers(RunningConfig())
            .first { it.name == "context_ratio" }
        // 配置预算 131072 下 60000 token 不应触发；profile 窗口 65536 时 60000 已超 80%
        assertFalse(ratio.shouldCompact(CompactionContext(60_000, 131_072, 4, 2)))
        assertTrue(ratio.shouldCompact(CompactionContext(60_000, 65_536, 4, 2)))
    }
}
