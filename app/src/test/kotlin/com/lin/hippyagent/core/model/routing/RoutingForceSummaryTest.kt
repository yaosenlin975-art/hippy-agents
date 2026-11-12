package com.lin.hippyagent.core.model.routing

import com.lin.hippyagent.core.model.ModelMessage
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RoutingForceSummaryTest {

    private val history = listOf(
        ModelMessage(role = "user", content = "第一个问题"),
        ModelMessage(role = "assistant", content = "第一个回答"),
        ModelMessage(role = "user", content = "第二个问题")
    )

    @Test
    fun `模型返回正常时加原因前缀并透传 light 模型`() = runTest {
        val client = FakeModelClient { FakeModelClient.reply("  关键决策：保留方案 A  ") }
        val summary = ForceSummary.forceSummary(history, ForceSummaryReason.STUCK, client, "lite")

        assertEquals("[STUCK] 关键决策：保留方案 A", summary)

        val request = client.requests.single()
        assertEquals("lite", request.model)
        assertEquals(0.3f, request.temperature)
        assertFalse(request.stream)
        assertEquals(history.size + 1, request.messages.size)
        assertEquals("user", request.messages.last().role)
        assertTrue(request.messages.last().content.contains("总结"))
    }

    @Test
    fun `模型输出里的幻觉工具标记被剥离`() {
        assertEquals("最终答案", ForceSummary.stripHallucinatedToolMarkup("<<<NEEDS_PRO>>>最终答案"))
        assertEquals("结论", ForceSummary.stripHallucinatedToolMarkup("<<<NEEDS_PRO: 需要更强模型>>>结论"))
        assertEquals("正文", ForceSummary.stripHallucinatedToolMarkup("<dsml tool=\"x\">正文</dsml>"))
        assertEquals("正文", ForceSummary.stripHallucinatedToolMarkup("<DSML tool=\"x\">正文</DSML>"))
    }

    @Test
    fun `模型返回空内容时走回退摘要`() = runTest {
        val summary = ForceSummary.forceSummary(
            history,
            ForceSummaryReason.CONTEXT_GUARD,
            FakeModelClient { FakeModelClient.reply("   ") },
            "lite"
        )

        assertTrue(summary.startsWith("[CONTEXT_GUARD]"))
        assertTrue(summary.contains("强制摘要-回退模式"))
        assertTrue(summary.contains("用户请求:"))
        assertTrue(summary.contains("第一个问题"))
        assertTrue(summary.contains("共 3 条消息"))
    }

    @Test
    fun `模型调用抛异常时走回退摘要`() = runTest {
        val summary = ForceSummary.forceSummary(
            history,
            ForceSummaryReason.ABORTED,
            FakeModelClient { throw RuntimeException("network down") },
            "lite"
        )

        assertTrue(summary.startsWith("[ABORTED]"))
        assertTrue(summary.contains("强制摘要-回退模式"))
        assertTrue(summary.contains("第一个回答"))
    }

    @Test
    fun `回退摘要只保留最近三条同类消息且截断到 150 字`() = runTest {
        val many = (1..5).map { ModelMessage(role = "user", content = "问题$it-" + "字".repeat(200)) }
        val summary = ForceSummary.forceSummary(
            many,
            ForceSummaryReason.STUCK,
            FakeModelClient { FakeModelClient.reply("") },
            "lite"
        )

        assertFalse(summary.contains("问题1-"))
        assertFalse(summary.contains("问题2-"))
        assertTrue(summary.contains("问题3-"))
        assertTrue(summary.contains("问题5-"))
        // 每条内容截断到 150 字：200 个「字」不会完整出现
        assertFalse(summary.contains("字".repeat(151)))
    }
}
