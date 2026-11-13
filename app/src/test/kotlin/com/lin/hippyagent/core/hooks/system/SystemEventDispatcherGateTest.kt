package com.lin.hippyagent.core.hooks.system

import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * M23：系统事件在飞闸门 —— 连续事件只放行一个回合，参数可注入。
 * SystemEventDispatcher.onEvent 用同一闸门放行：tryEnter 成功才启动回合，
 * exit 在回合 finally 中归还容量。
 */
class SystemEventDispatcherGateTest {

    @Test
    fun `连续投递10个事件只放行1个`() = runTest {
        val gate = SystemEventGate(maxConcurrent = 1)
        val results = mutableListOf<Boolean>()
        val jobs = (1..10).map {
            launch { results.add(gate.tryEnter()) }
        }
        jobs.forEach { it.join() }
        assertEquals("10 个连续事件只放行 1 个", 1, results.count { it })
        assertEquals("其余 9 个应被丢弃", 9, results.count { !it })
    }

    @Test
    fun `回合结束后闸门恢复放行`() = runTest {
        val gate = SystemEventGate(maxConcurrent = 1)
        assertTrue(gate.tryEnter())
        assertFalse("在飞回合未结束时后续事件应被丢弃", gate.tryEnter())
        gate.exit()
        assertTrue("上一回合结束后应可再次进入", gate.tryEnter())
        gate.exit()
    }

    @Test
    fun `并发上限参数可注入`() = runTest {
        val gate = SystemEventGate(maxConcurrent = 2)
        assertTrue(gate.tryEnter())
        assertTrue(gate.tryEnter())
        assertFalse("超出注入上限的事件应被丢弃", gate.tryEnter())
        gate.exit()
        gate.exit()
        assertTrue("容量归还后应可再次进入", gate.tryEnter())
        gate.exit()
    }
}
