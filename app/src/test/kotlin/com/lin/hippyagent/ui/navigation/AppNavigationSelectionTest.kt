package com.lin.hippyagent.ui.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * M30 回归（卡 07580f7c）：退出群聊不得把伪 agentId "group" 写进全局 Agent 选择。
 */
class AppNavigationSelectionTest {

    @Test
    fun `退出群聊恢复进入前的真实 agent`() {
        val written = mutableListOf<String>()
        val restored = restoreAgentSelectionAfterGroupChat("agent-a") { written.add(it) }

        assertTrue(restored)
        assertEquals(listOf("agent-a"), written)
    }

    @Test
    fun `没有进入前选择时不写入任何值`() {
        val written = mutableListOf<String>()

        assertFalse(restoreAgentSelectionAfterGroupChat(null) { written.add(it) })
        assertFalse(restoreAgentSelectionAfterGroupChat("   ") { written.add(it) })
        assertTrue(written.isEmpty())
    }

    @Test
    fun `伪 agentId group 永远不会被写入`() {
        val written = mutableListOf<String>()

        assertFalse(restoreAgentSelectionAfterGroupChat(GROUP_PSEUDO_AGENT_ID) { written.add(it) })
        assertTrue(written.none { it == GROUP_PSEUDO_AGENT_ID })
        assertTrue(written.isEmpty())
    }
}
