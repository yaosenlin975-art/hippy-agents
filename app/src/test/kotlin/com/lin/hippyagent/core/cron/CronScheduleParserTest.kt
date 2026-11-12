package com.lin.hippyagent.core.cron

import java.util.Calendar
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CronScheduleParserTest {

    private val shanghai = TimeZone.getTimeZone("Asia/Shanghai")
    private val parser = CronScheduleParser(shanghai)

    @Test
    fun parse_stepWildcard_expandsToExplicitSet() {
        val schedule = parser.parse("*/5 * * * *")
        assertEquals((0..55 step 5).toSet(), schedule.minute)
        assertEquals((0..23).toSet(), schedule.hour)
        assertNull(schedule.second)
    }

    @Test
    fun parse_list_keepsOnlyListedValues() {
        val schedule = parser.parse("1,3,5 * * * *")
        assertEquals(setOf(1, 3, 5), schedule.minute)
    }

    @Test
    fun parse_dayOfWeekRange_keepsWeekdays() {
        val schedule = parser.parse("0 9 * * 1-5")
        assertEquals(setOf(0), schedule.minute)
        assertEquals(setOf(9), schedule.hour)
        assertEquals(setOf(1, 2, 3, 4, 5), schedule.dayOfWeek)
        assertEquals((1..31).toSet(), schedule.dayOfMonth)
    }

    @Test
    fun parse_star_isFullRange() {
        val schedule = parser.parse("* * * * *")
        assertEquals((0..59).toSet(), schedule.minute)
        assertEquals((0..23).toSet(), schedule.hour)
        assertEquals((1..31).toSet(), schedule.dayOfMonth)
        assertEquals((1..12).toSet(), schedule.month)
        assertEquals((0..6).toSet(), schedule.dayOfWeek)
    }

    @Test
    fun parse_sixFields_stepOnSecond() {
        val schedule = parser.parse("*/10 * * * * *")
        assertEquals((0..50 step 10).toSet(), schedule.second)
        assertEquals((0..59).toSet(), schedule.minute)
    }

    @Test
    fun nextFireTime_everyMinute_withinOneMinute() {
        val from = at(2026, Calendar.NOVEMBER, 13, 10, 0, 30)
        val next = parser.nextFireTime("* * * * *", from)
        assertTrue(next != null)
        assertTrue(next!! > from)
        assertTrue(next - from <= 60_000L)
    }

    @Test
    fun nextFireTime_weekdayAtNine_skipsWeekend() {
        // 2026-11-13 is a Friday; next weekday 09:00 is Monday 2026-11-16 09:00.
        val from = at(2026, Calendar.NOVEMBER, 13, 10, 0, 0)
        val next = parser.nextFireTime("0 9 * * 1-5", from)
        assertEquals(at(2026, Calendar.NOVEMBER, 16, 9, 0, 0), next)
    }

    @Test
    fun nextFireTime_invalidExpression_returnsNull() {
        assertNull(parser.nextFireTime("not a cron"))
        assertNull(parser.nextFireTime("* * *"))
    }

    @Test
    fun parse_fieldOutOfRange_clampsToMinimum() {
        val schedule = parser.parse("* * * * 9")
        assertEquals(setOf(0), schedule.dayOfWeek)
    }

    private fun at(year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int): Long =
        Calendar.getInstance(shanghai).apply {
            clear()
            set(year, month, day, hour, minute, second)
        }.timeInMillis
}
