package com.lin.hippyagent.core.tools.web

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * browser_wait 改为 Kotlin 侧轮询后的契约回归。
 *
 * 历史缺陷：WAIT_ELEMENT 在页面里返回 Promise，而 evaluateJavascript 不会等待 Promise，
 * 且解析端按 success 判定、脚本返回的是 found —— browser_wait 恒报 Element not found。
 */
class WaitForConditionTest {

    @Test
    fun `第 3 次检查命中即返回 true，耗时符合轮询间隔`() = runTest {
        var attempts = 0
        val found = waitForCondition(timeoutMs = 1_000, intervalMs = 100) {
            attempts++
            attempts >= 3
        }
        assertTrue(found)
        assertEquals(3, attempts)
        assertEquals(200L, testScheduler.currentTime)
    }

    @Test
    fun `始终不命中时按超时返回 false`() = runTest {
        var attempts = 0
        val found = waitForCondition(timeoutMs = 500, intervalMs = 100) {
            attempts++
            false
        }
        assertFalse(found)
        assertTrue("应至少轮询一次", attempts >= 1)
        assertTrue("不应超过超时时间", testScheduler.currentTime <= 500L)
    }

    @Test
    fun `非法超时不抛异常而是直接失败`() = runTest {
        var checked = false
        val found = waitForCondition(timeoutMs = 0) {
            checked = true
            false
        }
        assertFalse(found)
        assertFalse("超时 <=0 时不应再发起检查", checked)
    }
}