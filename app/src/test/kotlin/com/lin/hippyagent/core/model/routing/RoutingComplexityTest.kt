package com.lin.hippyagent.core.model.routing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RoutingComplexityTest {

    @Test
    fun `中文消息按字符数折半估算 CJK token`() {
        val c = MessageComplexityExtractor.extract("你好世界")
        assertEquals(4, c.totalLength)
        assertEquals(2, c.cjkTokenEstimate)
        assertEquals(0, c.codeBlockCount)
        assertEquals(0f, c.toolCallDensity)
    }

    @Test
    fun `一对代码围栏算一个代码块`() {
        val c = MessageComplexityExtractor.extract("```kotlin\nval a = 1\n```")
        assertEquals(1, c.codeBlockCount)
    }

    @Test
    fun `工具调用密度按每百字符计算`() {
        val c = MessageComplexityExtractor.extract("0123456789", toolCallCount = 2)
        assertEquals(20f, c.toolCallDensity)
    }

    @Test
    fun `中英文问号都计入问题数`() {
        val c = MessageComplexityExtractor.extract("怎么用? 为什么？")
        assertEquals(2, c.questionCount)
    }

    @Test
    fun `技术术语按词边界计数`() {
        val c = MessageComplexityExtractor.extract("Kotlin 和 Java 的 API")
        assertEquals(3, c.technicalTermCount)

        // JavaScript 不应被 \bJava\b 命中
        val js = MessageComplexityExtractor.extract("JavaScript")
        assertEquals(1, js.technicalTermCount)
    }

    @Test
    fun `历史 token 与多模态标记原样带入`() {
        val c = MessageComplexityExtractor.extract("hi", historyTokenEstimate = 1234, hasMultimodal = true)
        assertEquals(1234, c.historyContextSize)
        assertTrue(c.hasMultimodal)
    }

    @Test
    fun `空消息不抛异常且各项为 0`() {
        val c = MessageComplexityExtractor.extract("")
        assertEquals(0, c.totalLength)
        assertEquals(0f, c.toolCallDensity)
        assertEquals(0f, c.compositeScore)
    }

    @Test
    fun `各维度拉满时综合评分封顶为 1`() {
        val c = MessageComplexity(
            cjkTokenEstimate = 500,
            codeBlockCount = 5,
            toolCallDensity = 1f,
            totalLength = 4000,
            questionCount = 10,
            technicalTermCount = 15,
            historyContextSize = 8000,
            hasMultimodal = true
        )
        assertEquals(1f, c.compositeScore)
    }

    @Test
    fun `单一长度维度按权重计入综合评分`() {
        val c = MessageComplexity(
            cjkTokenEstimate = 0,
            codeBlockCount = 0,
            toolCallDensity = 0f,
            totalLength = 4000,
            questionCount = 0,
            technicalTermCount = 0
        )
        // 长度归一化到 1.0，权重 0.12
        assertEquals(0.12f, c.compositeScore)
        assertFalse(c.compositeScore > 0.12f)
    }
}
