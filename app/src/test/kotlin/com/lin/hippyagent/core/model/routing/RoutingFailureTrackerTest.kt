package com.lin.hippyagent.core.model.routing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RoutingFailureTrackerTest {

    @Test
    fun `连续失败达到阈值只升级一次`() {
        val tracker = TurnFailureTracker()

        assertFalse(tracker.noteFailure(TurnFailureTracker.FailureSignal.SEARCH_MISMATCH))
        assertFalse(tracker.noteFailure(TurnFailureTracker.FailureSignal.TRUNCATED))
        assertTrue(tracker.noteFailure(TurnFailureTracker.FailureSignal.REPEAT_LOOP))
        assertFalse(tracker.noteFailure(TurnFailureTracker.FailureSignal.SCAVENGED))
        assertTrue(tracker.isEscalated)
    }

    @Test
    fun `未达阈值不升级`() {
        val tracker = TurnFailureTracker(threshold = 3)
        assertFalse(tracker.noteFailure(TurnFailureTracker.FailureSignal.SCAVENGED))
        assertFalse(tracker.isEscalated)
    }

    @Test
    fun `阈值可配置且首个失败即可升级`() {
        val tracker = TurnFailureTracker(threshold = 1)
        assertTrue(tracker.noteFailure(TurnFailureTracker.FailureSignal.SEARCH_MISMATCH))
        assertTrue(tracker.isEscalated)
    }

    @Test
    fun `reset 后计数与升级状态一起清零`() {
        val tracker = TurnFailureTracker()
        repeat(3) { tracker.noteFailure(TurnFailureTracker.FailureSignal.TRUNCATED) }
        assertTrue(tracker.isEscalated)

        tracker.reset()
        assertFalse(tracker.isEscalated)
        assertFalse(tracker.noteFailure(TurnFailureTracker.FailureSignal.TRUNCATED))
        assertFalse(tracker.noteFailure(TurnFailureTracker.FailureSignal.TRUNCATED))
        assertTrue(tracker.noteFailure(TurnFailureTracker.FailureSignal.TRUNCATED))
    }

    @Test
    fun `默认阈值为 3`() {
        assertEquals(3, TurnFailureTracker.DEFAULT_THRESHOLD)
    }
}
