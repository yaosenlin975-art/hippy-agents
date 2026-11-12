package com.lin.hippyagent.core.agent.loop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * M4：循环检测必须用真实结果文本补判，且不能把「正常的多步重试」误判成循环。
 */
class LoopDetectionResultTest {

    private fun result(level: ToolLoopDetection.LoopLevel, pattern: ToolLoopDetection.LoopPattern?) =
        ToolLoopDetection.DetectionResult(level, pattern, "", "")

    @Test
    fun `同工具同结果连续达到阈值判定为循环`() {
        val detector = ToolLoopDetection()
        var last = result(ToolLoopDetection.LoopLevel.NONE, null)
        repeat(10) {
            last = detector.checkAndRecord("read_file", "{\"path\":\"a.txt\"}", "same output")
        }
        assertEquals(ToolLoopDetection.LoopLevel.WARN, last.level)
        assertEquals(ToolLoopDetection.LoopPattern.GENERIC_REPEAT, last.pattern)
    }

    @Test
    fun `多步重试结果在变化时不判定循环`() {
        val detector = ToolLoopDetection()
        repeat(15) { attempt ->
            val detection = detector.checkAndRecord(
                toolName = "read_file",
                paramsJson = "{\"path\":\"a.txt\"}",
                resultText = "attempt-$attempt"
            )
            assertEquals(
                "第 $attempt 次结果不同，属于正常重试，不应判定循环",
                ToolLoopDetection.LoopLevel.NONE,
                detection.level
            )
        }
    }

    @Test
    fun `执行前判定最多 WARN 不熔断`() {
        val detector = ToolLoopDetection()
        var last = result(ToolLoopDetection.LoopLevel.NONE, null)
        repeat(40) {
            detector.recordResult("shell", "{\"cmd\":\"ls\"}", "same")
            last = detector.checkPreExecution("shell", "{\"cmd\":\"ls\"}")
        }
        assertNotEquals(ToolLoopDetection.LoopLevel.CRITICAL, last.level)
        assertTrue(last.level == ToolLoopDetection.LoopLevel.WARN || last.level == ToolLoopDetection.LoopLevel.NONE)
    }

    @Test
    fun `签名区分参数与结果两个维度`() {
        val detector = ToolLoopDetection()
        val sameParamsDifferentResult = detector.signature("t", "{\"a\":1}", "x") to
            detector.signature("t", "{\"a\":1}", "y")
        val sameResultDifferentParams = detector.signature("t", "{\"a\":1}", "x") to
            detector.signature("t", "{\"a\":2}", "x")

        assertNotEquals(sameParamsDifferentResult.first.resultHash, sameParamsDifferentResult.second.resultHash)
        assertNotEquals(sameResultDifferentParams.first.paramsHash, sameResultDifferentParams.second.paramsHash)
    }
}
