package com.lin.hippyagent.core.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * M1：入队快照必须真的前进，不能因为「当前没有订阅者」而停在旧值。
 */
class MessageQueueSnapshotTest {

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
}
