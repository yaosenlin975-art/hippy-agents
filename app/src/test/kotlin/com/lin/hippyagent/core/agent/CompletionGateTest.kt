package com.lin.hippyagent.core.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CompletionGateTest {

    @Test
    fun `纯问答轮不触发门禁`() {
        val verdict = CompletionGate.evaluate(
            userRequest = "解释一下 Kotlin 协程的挂起机制",
            reply = "协程通过 suspend 函数在编译期生成状态机……",
            activity = TurnActivity()
        )

        assertEquals(CompletionVerdict.COMPLETED, verdict)
    }

    @Test
    fun `执行请求只输出文本且声称完成时判叙述型未完成`() {
        val verdict = CompletionGate.evaluate(
            userRequest = "帮我修复登录失败的问题",
            reply = "已修复登录问题。",
            activity = TurnActivity()
        )

        assertEquals(CompletionVerdict.NARRATION_ONLY, verdict)
        assertTrue(CompletionGate.needsFollowUp(verdict))
    }

    @Test
    fun `执行请求下反问澄清不算未完成`() {
        val verdict = CompletionGate.evaluate(
            userRequest = "帮我修复登录失败的问题",
            reply = "需要先确认：你希望改密码校验还是会话过期逻辑？",
            activity = TurnActivity()
        )

        assertEquals(CompletionVerdict.COMPLETED, verdict)
    }

    @Test
    fun `有变更但没有验证判未验证`() {
        val verdict = CompletionGate.evaluate(
            userRequest = "修复登录失败的问题",
            reply = "已修改登录校验逻辑。",
            activity = TurnActivity(toolCallCount = 1, successfulMutationCount = 1)
        )

        assertEquals(CompletionVerdict.UNVERIFIED, verdict)
    }

    @Test
    fun `验证命令失败同样判未验证`() {
        val verdict = CompletionGate.evaluate(
            userRequest = "修复登录失败的问题",
            reply = "已修改并跑过测试。",
            activity = TurnActivity(
                toolCallCount = 2,
                successfulMutationCount = 1,
                verificationCount = 1,
                verificationPassed = false
            )
        )

        assertEquals(CompletionVerdict.UNVERIFIED, verdict)
    }

    @Test
    fun `有变更且验证通过判完成`() {
        val verdict = CompletionGate.evaluate(
            userRequest = "修复登录失败的问题",
            reply = "已修改并通过单测。",
            activity = TurnActivity(
                toolCallCount = 2,
                successfulMutationCount = 1,
                verificationCount = 1,
                verificationPassed = true
            )
        )

        assertEquals(CompletionVerdict.COMPLETED, verdict)
    }

    @Test
    fun `步数耗尽与流截断是独立状态`() {
        assertEquals(
            CompletionVerdict.STEPS_EXHAUSTED,
            CompletionGate.evaluate("修复问题", "", TurnActivity(), stepsExhausted = true)
        )
        assertEquals(
            CompletionVerdict.STREAM_TRUNCATED,
            CompletionGate.evaluate("修复问题", "", TurnActivity(), streamTruncated = true)
        )
    }

    @Test
    fun `工具活动归类覆盖变更与验证`() {
        val mutation = classifyToolActivity("write_file", """{"path":"a.kt"}""", true)
        assertEquals(1, mutation.successfulMutationCount)
        assertEquals(1, mutation.toolCallCount)
        assertEquals(0, mutation.verificationCount)

        val verification = classifyToolActivity("execute_shell", """{"command":"gradlew testDebugUnitTest"}""", true)
        assertEquals(1, verification.verificationCount)
        assertTrue(verification.verificationPassed)
        assertEquals(0, verification.successfulMutationCount)

        val read = classifyToolActivity("read_file", """{"path":"a.kt"}""", true)
        assertEquals(0, read.successfulMutationCount)
        assertEquals(0, read.verificationCount)
    }
}
