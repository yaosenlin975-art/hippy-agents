package com.lin.hippyagent.core.agent

import com.lin.hippyagent.core.agent.collaboration.AgentResult
import com.lin.hippyagent.core.agent.collaboration.selectBestResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * M6：BEST 必须是确定性选择，不依赖结果的插入/完成顺序。
 */
class AggregatorBestTest {

    private val short = AgentResult(agentId = "agent-a", success = true, content = "短")
    private val long = AgentResult(agentId = "agent-b", success = true, content = "更长的结论内容")

    @Test
    fun `BEST 选择与输入顺序无关`() {
        val forward = selectBestResult(listOf(short, long))
        val backward = selectBestResult(listOf(long, short))

        assertEquals(forward, backward)
        assertTrue("BEST 应选中信息量更大的结果", forward.contains("更长的结论内容"))
        assertTrue(forward.contains("agent-b"))
    }

    @Test
    fun `同长度时用 agentId 兜底保证确定性`() {
        val a = AgentResult(agentId = "agent-a", success = true, content = "same")
        val b = AgentResult(agentId = "agent-b", success = true, content = "same")

        assertEquals(selectBestResult(listOf(a, b)), selectBestResult(listOf(b, a)))
    }

    @Test
    fun `失败结果不参与 BEST`() {
        val failed = AgentResult(agentId = "agent-z", success = false, content = "失败但很长很长很长的内容")
        val best = selectBestResult(listOf(failed, short))

        assertTrue(best.contains("short") || best.contains("短"))
    }
}
