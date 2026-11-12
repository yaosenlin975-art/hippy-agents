package com.lin.hippyagent.core.model.routing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RoutingClassifierTest {

    private fun complexity(
        cjk: Int = 0,
        code: Int = 0,
        tool: Float = 0f,
        length: Int = 0,
        questions: Int = 0,
        tech: Int = 0,
        history: Int = 0,
        multimodal: Boolean = false
    ) = MessageComplexity(
        cjkTokenEstimate = cjk,
        codeBlockCount = code,
        toolCallDensity = tool,
        totalLength = length,
        questionCount = questions,
        technicalTermCount = tech,
        historyContextSize = history,
        hasMultimodal = multimodal
    )

    @Test
    fun `空消息判 LIGHT 且评分为 0`() {
        val result = RuleClassifier().classify(complexity())
        assertEquals(ComplexityLevel.LIGHT, result.level)
        assertEquals(0f, result.score)
        assertEquals(1, result.reasons.size)
        assertTrue(result.reasons.first().contains("综合评分"))
        assertTrue(result.reasons.first().contains("<"))
    }

    @Test
    fun `代码块数量达到阈值强制 HEAVY`() {
        val result = RuleClassifier().classify(complexity(code = 3))
        assertEquals(ComplexityLevel.HEAVY, result.level)
        assertTrue(result.reasons.any { it.contains("代码块数量多") })
    }

    @Test
    fun `技术术语达到阈值强制 HEAVY`() {
        val result = RuleClassifier().classify(complexity(tech = 8))
        assertEquals(ComplexityLevel.HEAVY, result.level)
        assertTrue(result.reasons.any { it.contains("技术术语密集") })
    }

    @Test
    fun `CJK 文本量达到阈值强制 HEAVY`() {
        val result = RuleClassifier().classify(complexity(cjk = 300))
        assertEquals(ComplexityLevel.HEAVY, result.level)
        assertTrue(result.reasons.any { it.contains("大量CJK文本") })
    }

    @Test
    fun `上下文长度达到阈值强制 HEAVY`() {
        val result = RuleClassifier().classify(complexity(history = 6000))
        assertEquals(ComplexityLevel.HEAVY, result.level)
        assertTrue(result.reasons.any { it.contains("上下文过长") })
    }

    @Test
    fun `多模态强制 HEAVY`() {
        val result = RuleClassifier().classify(complexity(multimodal = true))
        assertEquals(ComplexityLevel.HEAVY, result.level)
        assertTrue(result.reasons.any { it.contains("多模态") })
    }

    @Test
    fun `评分恰好等于阈值判 HEAVY 低于阈值判 LIGHT`() {
        // totalLength=4000 → lengthNorm=1.0，权重 0.12 → 综合评分恰为 0.12f
        val atThreshold = RuleClassifier(threshold = 0.12f).classify(complexity(length = 4000))
        assertEquals(0.12f, atThreshold.score)
        assertEquals(ComplexityLevel.HEAVY, atThreshold.level)
        assertTrue(atThreshold.reasons.first().contains(">="))

        val aboveThreshold = RuleClassifier(threshold = 0.13f).classify(complexity(length = 4000))
        assertEquals(ComplexityLevel.LIGHT, aboveThreshold.level)
        assertTrue(aboveThreshold.reasons.first().contains("<"))
    }

    @Test
    fun `含代码块强制走 CLOUD`() {
        val decision = RuleClassifier().classifyRoute(complexity(code = 1))
        assertEquals(RouteTarget.CLOUD, decision.target)
        assertEquals(1.0f, decision.confidence)
        assertTrue(decision.reason.contains("含代码块"))
    }

    @Test
    fun `技术术语达到 5 个强制走 CLOUD`() {
        val decision = RuleClassifier().classifyRoute(complexity(tech = 5))
        assertEquals(RouteTarget.CLOUD, decision.target)
        assertTrue(decision.reason.contains("技术术语密集"))
    }

    @Test
    fun `多模态强制走 CLOUD`() {
        val decision = RuleClassifier().classifyRoute(complexity(multimodal = true))
        assertEquals(RouteTarget.CLOUD, decision.target)
        assertTrue(decision.reason.contains("多模态"))
    }

    @Test
    fun `超长 CJK 消息强制走 CLOUD`() {
        val decision = RuleClassifier().classifyRoute(complexity(cjk = 501))
        assertEquals(RouteTarget.CLOUD, decision.target)
        assertTrue(decision.reason.contains("超长消息"))
    }

    @Test
    fun `无代码无工具短消息走 ONDEVICE`() {
        val decision = RuleClassifier().classifyRoute(complexity(cjk = 10))
        assertEquals(RouteTarget.ONDEVICE, decision.target)
        assertEquals(0.9f, decision.confidence)
        assertTrue(decision.reason.contains("无代码+无工具+短消息"))
    }

    @Test
    fun `简单问答二档规则走 ONDEVICE`() {
        // 有工具密度 → 不走第一档；无技术术术语且 CJK < 150 → 第二档
        val decision = RuleClassifier().classifyRoute(complexity(cjk = 120, tool = 0.5f))
        assertEquals(RouteTarget.ONDEVICE, decision.target)
        assertTrue(decision.reason.contains("简单问答"))
    }

    @Test
    fun `介于两档之间交 LLM 路由器判 UNCERTAIN`() {
        val decision = RuleClassifier().classifyRoute(complexity(cjk = 200, tool = 0.5f, tech = 1))
        assertEquals(RouteTarget.UNCERTAIN, decision.target)
        assertEquals(0.5f, decision.confidence)
        assertEquals("NEEDS_LLM_ROUTER", decision.reason)
        assertFalse(decision.reason.isBlank())
    }
}
