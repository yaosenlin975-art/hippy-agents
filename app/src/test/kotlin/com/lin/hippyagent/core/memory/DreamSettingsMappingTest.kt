package com.lin.hippyagent.core.memory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** DreamScreen 六项落盘配置 ↔ 三阶段调度配置(DreamConfig)映射断言 */
class DreamSettingsMappingTest {

    @Test
    fun defaultSettings_preserveSchedulerDefaults() {
        val config = DreamSettings().toDreamConfig()
        assertTrue(config.light.enabled)
        assertTrue(config.deep.enabled)
        assertTrue(config.rem.enabled)
        assertEquals(6, config.light.intervalHours)
        assertEquals(24, config.deep.intervalHours)
        assertEquals(168, config.rem.intervalHours)
        assertTrue(config.execution.requireCharging)
        assertTrue(config.execution.requireWifi)
        assertTrue(config.execution.requireIdle)
        assertEquals(30, DreamSettings().retentionDays)
    }

    @Test
    fun modifiedInterval_mapsToDeepPhaseOnly() {
        val config = DreamSettings(dreamIntervalHours = 12).toDreamConfig()
        assertEquals(12, config.deep.intervalHours)
        // Light/REM 保持各自既定节奏（6h 去重 / 168h REM）
        assertEquals(6, config.light.intervalHours)
        assertEquals(168, config.rem.intervalHours)
    }

    @Test
    fun disabledSwitch_disablesAllPhases() {
        val config = DreamSettings(dreamEnabled = false).toDreamConfig()
        assertFalse(config.light.enabled)
        assertFalse(config.deep.enabled)
        assertFalse(config.rem.enabled)
    }

    @Test
    fun constraintSwitches_mapToExecutionConfig() {
        val config = DreamSettings(
            dreamOnCharge = false,
            dreamOnWifi = false,
            dreamOnIdle = false
        ).toDreamConfig()
        assertFalse(config.execution.requireCharging)
        assertFalse(config.execution.requireWifi)
        assertFalse(config.execution.requireIdle)
    }
}
