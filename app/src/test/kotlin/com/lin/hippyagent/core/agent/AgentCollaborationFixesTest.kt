package com.lin.hippyagent.core.agent

import com.lin.hippyagent.core.agent.collaboration.AgentResult
import com.lin.hippyagent.core.agent.collaboration.selectBestResult
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * M1：入队快照必须真的前进，不能因为「当前没有订阅者」而停在旧值。
 * M2：投递回调改成强引用 + 显式解除；回调缺失时返回明确结果，消息仍可从缓冲恢复。
 * M6：BEST 聚合改为确定性选择。
 */
class AgentCollaborationFixesTest {

    @Test
    fun `无订阅者入队后快照状态真的前进`() {
        val manager = MessageQueueManager()
        val before = manager.queueItems.value

        manager.enqueue(QueuedMessage(content = "m1", sessionId = "s", channelId = "c"))
        val afterFirst = manager.queueItems.value
        assertNotEquals("入队后快照必须变化，而不是停在空列表", before, afterFirst)
        assertEquals(1, afterFirst.size)
        assertEquals("m1", afterFirst.first().content)

        manager.enqueue(QueuedMessage(content = "m2", sessionId = "s", channelId = "c"))
        val afterSecond = manager.queueItems.value
        assertEquals("第二次入队后快照应前进到 2 条", 2, afterSecond.size)
        assertEquals(listOf("m1", "m2"), afterSecond.map { it.content })
    }

    @Test
    fun `解除回调后路由返回 BUFFERED_ONLY 且消息仍可恢复`() {
        val router = AgentMessageRouter()
        val received = mutableListOf<AgentMessage>()
        router.setDeliveryCallback { received.add(it) }

        val delivered = router.routeMessage("a", "b", "hello", "s", "c")
        assertEquals(MessageDeliveryStatus.DELIVERED_TO_CALLBACK, delivered)
        assertEquals(1, received.size)

        router.clearCallback()
        assertTrue(!router.hasDeliveryCallback())

        val buffered = router.routeMessage("a", "b", "fallback", "s", "c")
        assertEquals(
            "回调缺失必须给出明确结果，不能静默吞掉",
            MessageDeliveryStatus.BUFFERED_ONLY,
            buffered
        )
        assertEquals("消息必须可从缓冲重放", 2, router.getMessagesForAgent("b").size)
        assertEquals("fallback", router.getMessagesForAgent("b").last().content)
    }

    @Test
    fun `BEST 聚合是确定性的：与输入顺序无关`() = runTest {
        val results = listOf(
            AgentResult(agentId = "agent-a", success = true, content = "短"),
            AgentResult(agentId = "agent-b", success = true, content = "更长的结论内容")
        )
        val forward = selectBestResult(results)
        val backward = selectBestResult(results.reversed())

        assertEquals(forward, backward)
        assertTrue("BEST 应选中信息量更大的结果", forward.contains("更长的结论内容"))
        assertTrue(forward.contains("agent-b"))
    }
}
