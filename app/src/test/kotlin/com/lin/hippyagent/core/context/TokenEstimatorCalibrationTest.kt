package com.lin.hippyagent.core.context

import com.lin.hippyagent.core.model.ModelMessage
import com.lin.hippyagent.core.model.routing.ContextLevel
import com.lin.hippyagent.core.model.routing.ContextManager
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TokenEstimatorCalibrationTest {

    private val estimator = TokenEstimator()

    @Test
    fun `chinese text is estimated at least one token per rune`() {
        val text = "你好世界，这是一段用于校准的中文文本。"
        val runeCount = text.codePointCount(0, text.length)

        assertTrue(
            "中文估算 ${estimator.count(text)} 不应低于码点数 $runeCount",
            estimator.count(text) >= runeCount
        )
    }

    @Test
    fun `chinese estimate is no longer below byte divisor result by huge margin`() {
        val text = "上下文压缩触发阈值校准"
        val runeCount = text.codePointCount(0, text.length)
        // 旧实现：33 字节 / 4 ≈ 8 tokens；新实现按码点下限至少 11
        assertEquals(runeCount, estimator.count(text))
        assertTrue("中文不应再被低估到码点以下", estimator.count(text) >= runeCount)
    }

    @Test
    fun `pure ascii estimate matches legacy byte divisor`() {
        val text = "The quick brown fox jumps over the lazy dog. 1234567890"
        val legacy = (text.toByteArray(Charsets.UTF_8).size / 4.0f).roundToInt()

        assertEquals("纯 ASCII 不应劣化", legacy, estimator.count(text))
    }

    @Test
    fun `emoji counts as rune not as bytes overestimate`() {
        val text = "🚀🚀🚀"
        assertEquals(3, estimator.count(text))
    }

    @Test
    fun `empty text stays zero`() {
        assertEquals(0, estimator.count(""))
    }

    @Test
    fun `routing context manager sees chinese load and folds earlier`() {
        // 6000 个中文字符：旧口径 ≈ 4500 tokens（窗口 10000 → 0.45，NORMAL），
        // 新口径 ≥ 6000 tokens（0.6 → FOLD_NORMAL）
        val content = "中".repeat(6000)
        val result = ContextManager.checkContextLevel(
            messages = listOf(ModelMessage(role = "user", content = content)),
            systemPrompt = "",
            modelContextWindow = 10_000
        )

        assertTrue("中文内容应被高估到 FOLD 区间，实际 ratio=${result.ratio}", result.ratio >= 0.5f)
        assertEquals(ContextLevel.FOLD_NORMAL, result.level)
    }
}
