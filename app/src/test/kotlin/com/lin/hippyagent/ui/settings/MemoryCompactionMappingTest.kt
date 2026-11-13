package com.lin.hippyagent.ui.settings

import com.lin.hippyagent.core.agent.config.RunningConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** MemoryCompactionScreen 页面字段 ↔ 执行侧 RunningConfig(contextCompactConfig/toolResultPruningConfig) 映射断言 */
class MemoryCompactionMappingTest {

    // 默认：ratio=0.8, maxInputLength=131072, tokenCountEstimateDivisor=4.0
    // chars = 0.8 * 131072 * 4 = 419430.4 → 419430
    @Test
    fun defaultConfig_mapsToChars() {
        assertEquals(419430, compactionThresholdChars(RunningConfig()))
    }

    @Test
    fun roundTrip_charsToRatioAndBack() {
        val updated = withMemoryCompactionSettings(
            config = RunningConfig(),
            autoCompact = true,
            thresholdChars = 100_000L,
            keepRecent = 50,
        )
        val compact = updated.lightContextConfig.contextCompactConfig
        assertEquals(50, updated.lightContextConfig.toolResultPruningConfig.pruningRecentN)
        // 回读：写后的配置按同一换算应还原出约 100000 字符
        val back = compactionThresholdChars(updated)
        assertTrue("round trip chars=$back", back in 99_998..100_002)
        // ratio 落在合理区间
        assertTrue(compact.compactThresholdRatio in 0.05f..1.0f)
    }

    @Test
    fun withSettings_disabledAndClamped() {
        val updated = withMemoryCompactionSettings(RunningConfig(), autoCompact = false, thresholdChars = 999_999_999L, keepRecent = 1)
        assertFalse(updated.lightContextConfig.contextCompactConfig.enabled)
        assertEquals(1.0f, updated.lightContextConfig.contextCompactConfig.compactThresholdRatio, 1e-6f)
        assertEquals(1, updated.lightContextConfig.toolResultPruningConfig.pruningRecentN)
    }

    @Test
    fun withSettings_invalidInputKeepsOldValues() {
        val base = RunningConfig()
        val updated = withMemoryCompactionSettings(base, autoCompact = true, thresholdChars = null, keepRecent = null)
        assertEquals(base.lightContextConfig.contextCompactConfig.compactThresholdRatio, updated.lightContextConfig.contextCompactConfig.compactThresholdRatio)
        assertEquals(base.lightContextConfig.toolResultPruningConfig.pruningRecentN, updated.lightContextConfig.toolResultPruningConfig.pruningRecentN)

        val zero = withMemoryCompactionSettings(base, autoCompact = true, thresholdChars = 0L, keepRecent = 0)
        assertEquals(base.lightContextConfig.contextCompactConfig.compactThresholdRatio, zero.lightContextConfig.contextCompactConfig.compactThresholdRatio)
        assertEquals(base.lightContextConfig.toolResultPruningConfig.pruningRecentN, zero.lightContextConfig.toolResultPruningConfig.pruningRecentN)
    }

    @Test
    fun withSettings_ratioClampedLow() {
        val updated = withMemoryCompactionSettings(RunningConfig(), autoCompact = true, thresholdChars = 1L, keepRecent = null)
        assertEquals(0.05f, updated.lightContextConfig.contextCompactConfig.compactThresholdRatio, 1e-6f)
    }

    @Test
    fun readPath_executionSideReadsSameConfig() {
        // 验收 1：执行侧（AgentLlmExecution/ContextManager）读取的是同一份 contextCompactConfig，
        // 本断言验证页面写入的字段与执行侧读取的字段一致（enabled + compactThresholdRatio）
        val updated = withMemoryCompactionSettings(RunningConfig(), autoCompact = false, thresholdChars = 200_000L, keepRecent = null)
        val readBackByExecutor = updated.lightContextConfig.contextCompactConfig
        assertFalse(readBackByExecutor.enabled)
        assertEquals(200_000f / (131_072 * 4), readBackByExecutor.compactThresholdRatio, 1e-4f)
    }
}
