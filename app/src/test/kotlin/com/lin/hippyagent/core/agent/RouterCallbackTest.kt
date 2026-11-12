package com.lin.hippyagent.core.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * M2：投递回调改强引用 + 显式解除；回调缺失时返回明确结果，消息仍可从缓冲恢复。
 */
class RouterCallbackTest {

    @Test
    fun `解除回调后路由返回 BUFFERED_ONLY 且消息仍可恢复`() {
        val router = AgentMessageRouter()
        val received = mutableListOf<AgentMessage>()
        router.setDeliveryCallback { received.add(it) }

        val delivered = router.routeMessage("a", "b", "hello", "s", "c")
        assertEquals(MessageDeliveryStatus.DELIVERED_TO_CALLBACK, delivered)
        assertEquals(1, received.size)

        router.clearCallback()
        assertFalse(router.hasDeliveryCallback())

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
    fun `回调抛异常时返回 BUFFERED_ONLY 而不丢消息`() {
        val router = AgentMessageRouter()
        router.setDeliveryCallback { throw IllegalStateException("callback broken") }

        val status = router.routeMessage("a", "b", "boom", "s", "c")

        assertEquals(MessageDeliveryStatus.BUFFERED_ONLY, status)
        assertEquals(1, router.getMessagesForAgent("b").size)
    }
}
