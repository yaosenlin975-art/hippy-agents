package com.lin.hippyagent.ui.settings.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CronScheduleParseTest {

    @Test
    fun `自定义字段保留原值不回落默认`() {
        val parsed = parseCronSchedule("7 3 * * 2")
        assertEquals(listOf("7", "3", "*", "*", "2"), parsed?.map { it.value })
        assertEquals("7 3 * * 2", parsed?.joinToString(" ") { it.value })
        assertTrue(parsed!![0].isCustom)
        assertTrue(parsed[1].isCustom)
        assertTrue(parsed[4].isCustom)
    }

    @Test
    fun `预设字段命中预设选项`() {
        val parsed = parseCronSchedule("*/5 9 * * 1-5")
        assertEquals(listOf("*/5", "9", "*", "*", "1-5"), parsed?.map { it.value })
        assertTrue(!parsed!![0].isCustom)
        assertTrue(!parsed[1].isCustom)
        assertTrue(!parsed[4].isCustom)
    }

    @Test
    fun `段数不是五段时返回null`() {
        assertNull(parseCronSchedule("0 0 * * * *"))
        assertNull(parseCronSchedule(""))
    }
}
