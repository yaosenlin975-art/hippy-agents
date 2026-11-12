package com.lin.hippyagent.core.context

import com.lin.hippyagent.core.agent.Agent
import com.lin.hippyagent.core.agent.session.MessageRole
import com.lin.hippyagent.core.agent.session.SessionMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/**
 * 压缩摘要固定字段模板验证（路线图 #5）。
 *
 * 断言 system prompt / user prompt 使用同一套字段，且样例摘要能按字段稳定解析。
 */
class CompactionSummaryFormatTest {

    private val sampleSummary = """
        ## 当前目标
        - 把压缩摘要改成固定字段模板

        ## 已完成
        - 接入四个压缩触发器 abf87ae

        ## 待办
        - 补 summary 解析单测

        ## 关键决策与约束
        - 阈值从 maxInputLength × 0.8 派生

        ## 涉及文件与路径
        - app/src/main/kotlin/com/lin/hippyagent/core/context/CompactionSummaryFormat.kt

        ## 未解决问题
        - 无

        ## 下一步
        - 跑 assembleDebug
    """.trimIndent()

    @Test
    fun `模板包含七个固定字段且标题唯一`() {
        val template = CompactionSummaryFormat.TEMPLATE
        CompactionSummaryFormat.SECTIONS.forEach { section ->
            val occurrences = Regex("(?m)^##\\s+" + Regex.escape(section) + "\\s*$").findAll(template).count()
            assertEquals("字段「$section」在模板中应出现一次", 1, occurrences)
        }
        assertEquals(7, CompactionSummaryFormat.SECTIONS.size)
    }

    @Test
    fun `压缩系统提示词与用户提示词都覆盖全部字段`() {
        CompactionSummaryFormat.SECTIONS.forEach { section ->
            assertTrue("COMPACT_SYSTEM_PROMPT 缺少字段：$section", Agent.COMPACT_SYSTEM_PROMPT.contains("## $section"))
        }

        val messages = listOf(
            SessionMessage(
                id = "m1",
                sessionId = "s1",
                role = MessageRole.USER,
                content = "帮我把摘要模板改成固定字段",
                timestamp = Instant.parse("2026-11-12T00:00:00Z")
            )
        )
        val prompt = ContextManager().buildCompactionPrompt(messages)
        CompactionSummaryFormat.SECTIONS.forEach { section ->
            assertTrue("buildCompactionPrompt 缺少字段：$section", prompt.contains("## $section"))
        }
    }

    @Test
    fun `样例摘要按字段解析且字段齐全`() {
        val parsed = CompactionSummaryFormat.parse(sampleSummary)

        assertEquals(CompactionSummaryFormat.SECTIONS, parsed.keys.toList())
        assertEquals("把压缩摘要改成固定字段模板", parsed.getValue(CompactionSummaryFormat.GOAL).removePrefix("- "))
        assertEquals(
            "app/src/main/kotlin/com/lin/hippyagent/core/context/CompactionSummaryFormat.kt",
            parsed.getValue(CompactionSummaryFormat.FILES).removePrefix("- ")
        )
        assertTrue(CompactionSummaryFormat.missingSections(sampleSummary).isEmpty())
    }

    @Test
    fun `缺失字段能被识别且忽略非固定标题`() {
        val partial = """
            ## 当前目标
            - 只写了一个字段

            ## 其它标题
            - 不在固定字段内

            ## 下一步
            - 补齐其余字段
        """.trimIndent()

        val parsed = CompactionSummaryFormat.parse(partial)
        assertEquals(
            listOf(CompactionSummaryFormat.GOAL, CompactionSummaryFormat.NEXT_STEP),
            parsed.keys.toList()
        )
        assertEquals(
            listOf(
                CompactionSummaryFormat.COMPLETED,
                CompactionSummaryFormat.PENDING,
                CompactionSummaryFormat.DECISIONS,
                CompactionSummaryFormat.FILES,
                CompactionSummaryFormat.OPEN_ISSUES
            ),
            CompactionSummaryFormat.missingSections(partial)
        )
    }

    @Test
    fun `空段落也算缺失`() {
        val summary = CompactionSummaryFormat.SECTIONS.joinToString("\n\n") { section ->
            when (section) {
                CompactionSummaryFormat.PENDING -> "## $section"
                else -> "## $section\n- 有内容"
            }
        }
        assertEquals(listOf(CompactionSummaryFormat.PENDING), CompactionSummaryFormat.missingSections(summary))
    }
}
