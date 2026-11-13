package com.lin.hippyagent.core.hooks.system

import android.content.Intent
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * M25：掉电广播语义回归 —— ACTION_POWER_DISCONNECTED 映射为独立掉电事件，
 * 不再误报为「开始充电」。
 */
class PowerEventMappingTest {

    @Test
    fun `掉电广播映射为 BATTERY_DISCHARGING 而非充电`() {
        val event = powerActionToSystemEvent(Intent.ACTION_POWER_DISCONNECTED)!!
        assertNotEquals("掉电不得映射为充电事件", SystemEventType.BATTERY_CHARGING, event.type)
        assertEquals(SystemEventType.BATTERY_DISCHARGING, event.type)
        assertEquals("false", event.payload["charging"])
    }

    @Test
    fun `接通电源与低电量映射保持不变`() {
        assertEquals(SystemEventType.BATTERY_CHARGING,
            powerActionToSystemEvent(Intent.ACTION_POWER_CONNECTED)?.type)
        assertEquals(SystemEventType.BATTERY_LOW,
            powerActionToSystemEvent(Intent.ACTION_BATTERY_LOW)?.type)
        assertEquals("true", powerActionToSystemEvent(Intent.ACTION_POWER_CONNECTED)?.payload?.get("charging"))
        assertNull("未知 action 不应触发事件", powerActionToSystemEvent("com.example.CUSTOM_ACTION"))
    }

    @Test
    fun `掉电事件文案不再是开始充电`() {
        val dispatcher = SystemEventDispatcher(
            context = mockk(relaxed = true),
            agentRegistry = mockk(relaxed = true),
            agentFactory = mockk(relaxed = true),
            sessionStore = mockk(relaxed = true)
        )
        val charging = dispatcher.buildEventPrompt(SystemEvent(SystemEventType.BATTERY_CHARGING, "battery"))
        val discharging = dispatcher.buildEventPrompt(SystemEvent(SystemEventType.BATTERY_DISCHARGING, "battery"))
        assertEquals("设备开始充电。", charging)
        assertTrue("掉电文案应说明已断开电源: $discharging", discharging.contains("断开电源"))
        assertFalse("掉电文案不得说成开始充电: $discharging", discharging.contains("开始充电"))
    }
}
