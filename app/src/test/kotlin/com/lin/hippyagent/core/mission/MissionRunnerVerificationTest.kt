package com.lin.hippyagent.core.mission

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * 回归测试（卡 70bd0164）：
 * 1) 只有「本轮新增 assistant 产出」才算成功；
 * 2) 验证命令以退出码判定，非 0 / 超时都算失败（不再把任意输出当成功）。
 */
class MissionRunnerVerificationTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val isWindows: Boolean =
        System.getProperty("os.name").orEmpty().lowercase().contains("win")

    private fun shell(): List<String> = if (isWindows) listOf("cmd", "/c") else listOf("sh", "-c")

    @Test
    fun `无新产出时不成功`() {
        assertFalse(isStorySuccessful(false, null))
        assertFalse(isStorySuccessful(false, VerificationOutcome(true, "验证通过")))
    }

    @Test
    fun `有新产出且无验证命令时成功`() {
        assertTrue(isStorySuccessful(true, null))
    }

    @Test
    fun `有新产出但验证失败时不成功`() {
        assertFalse(isStorySuccessful(true, VerificationOutcome(false, "验证失败(exit=3)")))
    }

    @Test
    fun `有新产出且验证通过时才成功`() {
        assertTrue(isStorySuccessful(true, VerificationOutcome(true, "验证通过")))
    }

    @Test(timeout = 30_000)
    fun `验证命令退出码 0 判通过`() = runBlocking {
        val outcome = runVerificationCommand(
            command = "exit 0",
            workspaceDir = tmp.root.absolutePath,
            timeoutMs = 15_000L,
            shell = shell()
        )
        assertTrue(outcome.detail, outcome.passed)
    }

    @Test(timeout = 30_000)
    fun `验证命令退出码非 0 判失败`() = runBlocking {
        val outcome = runVerificationCommand(
            command = "exit 3",
            workspaceDir = tmp.root.absolutePath,
            timeoutMs = 15_000L,
            shell = shell()
        )
        assertFalse(outcome.passed)
        assertTrue("详情应带退出码，实际 ${outcome.detail}", outcome.detail.contains("exit=3"))
    }

    @Test(timeout = 30_000)
    fun `验证命令超时判失败并强杀`() = runBlocking {
        val startMs = System.currentTimeMillis()
        val outcome = if (isWindows) {
            runVerificationCommand(
                command = "Start-Sleep -Seconds 60",
                workspaceDir = tmp.root.absolutePath,
                timeoutMs = 2_000L,
                shell = listOf("powershell", "-NoProfile", "-Command")
            )
        } else {
            runVerificationCommand(
                command = "sleep 60",
                workspaceDir = tmp.root.absolutePath,
                timeoutMs = 2_000L,
                shell = shell()
            )
        }
        val elapsed = System.currentTimeMillis() - startMs
        assertFalse("超时应判失败", outcome.passed)
        assertTrue("详情应标记超时，实际 ${outcome.detail}", outcome.detail.contains("超时"))
        assertTrue("应尽快返回，实际 ${elapsed}ms", elapsed < 15_000L)
    }

    @Test(timeout = 30_000)
    fun `工作目录不存在时返回异常而非误判成功`() = runBlocking {
        val outcome = runVerificationCommand(
            command = "exit 0",
            workspaceDir = java.io.File(tmp.root, "not-exists").absolutePath,
            timeoutMs = 5_000L,
            shell = shell()
        )
        assertFalse("工作目录不存在不应视为验证通过", outcome.passed)
        assertTrue("应给出异常详情，实际 ${outcome.detail}", outcome.detail.contains("异常"))
    }
}
