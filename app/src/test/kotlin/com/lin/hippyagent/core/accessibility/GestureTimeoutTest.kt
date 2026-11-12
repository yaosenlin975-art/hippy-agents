package com.lin.hippyagent.core.accessibility

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 手势派发超时保护回归。
 *
 * 背景：AccessibilityService 在服务被回收/手势被输入系统丢弃时不会回调 GestureResultCallback，
 * 裸 await 会让 interact()/PhoneAutomator 永久挂起。这里用虚拟时间验证「超时必返回、不挂起调用方」。
 * Android 侧真实回调绑定无法在 JVM 单测里跑，真机步骤见卡面。
 */
class GestureTimeoutTest {

    @Test
    fun `回调永不返回时按超时判定失败并结束等待`() = runTest {
        val start = testScheduler.currentTime
        val result = awaitGestureResult(3_000) { awaitCancellation() }
        assertFalse(result)
        assertEquals(3_000L, testScheduler.currentTime - start)
    }

    @Test
    fun `回调正常返回时原样透传结果`() = runTest {
        assertTrue(awaitGestureResult { true })
        assertFalse(awaitGestureResult { false })
    }

    @Test
    fun `超时时长可覆盖`() = runTest {
        val result = awaitGestureResult(500) {
            delay(10_000)
            true
        }
        assertFalse(result)
        assertEquals(500L, testScheduler.currentTime)
    }
}