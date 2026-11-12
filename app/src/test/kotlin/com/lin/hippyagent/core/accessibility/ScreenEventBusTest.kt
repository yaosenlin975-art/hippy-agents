package com.lin.hippyagent.core.accessibility

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ScreenEventBus 时间基准回归。
 *
 * 历史缺陷：emit 用墙钟 System.currentTimeMillis() 裁剪，但事件 timestamp 来自
 * AccessibilityEvent.eventTime（uptimeMillis），条件恒真 —— 缓冲一旦超过 100 条就被整体清空，
 * getRecentEvents(墙钟) 也永远为空。这里用注入时钟复算修复后的行为。
 */
class ScreenEventBusTest {

    private var clock = 1_000L
    private val bus = ScreenEventBus { clock }

    private fun event(at: Long) = ScreenEvent.WindowChanged(timestamp = at, packageName = "com.demo")

    @Test
    fun `超过旧阈值 100 条时不清空缓冲`() {
        repeat(150) { bus.emit(event(clock)) }
        assertEquals(150, bus.getRecentEvents(0).size)
    }

    @Test
    fun `裁剪只移除超过保留窗口的旧事件`() {
        repeat(3) { bus.emit(event(clock)) }
        val since = bus.currentElapsedMs()
        clock += 61_000
        bus.emit(event(clock))

        val recent = bus.getRecentEvents(since)
        assertEquals(1, recent.size)
        assertEquals(clock, recent.first().timestamp)
    }

    @Test
    fun `缓冲有硬上限，超出丢最旧`() {
        repeat(250) { bus.emit(event(clock)) }
        assertEquals(200, bus.getRecentEvents(0).size)
    }

    @Test
    fun `清除后不残留事件`() {
        repeat(5) { bus.emit(event(clock)) }
        bus.clear()
        assertTrue(bus.getRecentEvents(0).isEmpty())
    }
}