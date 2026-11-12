package com.lin.hippyagent.core.privilege

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean

/**
 * runProcessWithTimeout 回归测试（卡 11065bef）。
 *
 * 旧实现先串行读 stdout/stderr 到 EOF 再 waitFor：stderr 超过管道缓冲区
 * （约 64KB）时进程阻塞在写管道，waitFor 永不返回，超时也打断不了阻塞读。
 * 这里验证大 stderr 能并发读完、挂起进程能被超时强杀。
 */
class PrivilegeProcessRunnerTest {

    private val isWindows: Boolean =
        System.getProperty("os.name").orEmpty().lowercase().contains("win")

    /** 向 stderr 写约 1MB 后正常退出，stdout 输出 done */
    private fun largeStderrCommand(): List<String> = if (isWindows) {
        listOf(
            "powershell", "-NoProfile", "-Command",
            "[Console]::Error.Write(('e' * 1048576)); [Console]::Out.Write('done'); exit 0"
        )
    } else {
        listOf("sh", "-c", "yes e | head -c 1048576 1>&2; printf done; exit 0")
    }

    /** 静默挂起、永不自行退出的命令 */
    private fun hangingCommand(): List<String> = if (isWindows) {
        listOf("powershell", "-NoProfile", "-Command", "Start-Sleep -Seconds 60")
    } else {
        listOf("sh", "-c", "sleep 60")
    }

    @Test(timeout = 60_000)
    fun largeStderr_completesWithoutDeadlockAndKeepsFullOutput() {
        val process = ProcessBuilder(largeStderrCommand()).start()

        val result = runProcessWithTimeout(
            stdout = process.inputStream,
            stderr = process.errorStream,
            timeoutMs = 30_000L,
            waitForExit = { process.waitFor() },
            terminate = { process.destroyForcibly() }
        )

        assertFalse("1MB stderr 不应触发超时（管道死锁回归）", result.timedOut)
        assertEquals(0, result.exitCode)
        assertTrue(
            "stderr 应完整读到至少 1MB，实际 ${result.stderr.length} 字符",
            result.stderr.length >= 1024 * 1024
        )
        assertEquals("done", result.stdout)
    }

    @Test(timeout = 30_000)
    fun hangingProcess_timesOutAndIsTerminated() {
        val process = ProcessBuilder(hangingCommand()).start()
        val terminateCalled = AtomicBoolean(false)

        val startMs = System.currentTimeMillis()
        val result = runProcessWithTimeout(
            stdout = process.inputStream,
            stderr = process.errorStream,
            timeoutMs = 2_000L,
            waitForExit = { process.waitFor() },
            terminate = {
                terminateCalled.set(true)
                process.destroyForcibly()
            }
        )
        val elapsedMs = System.currentTimeMillis() - startMs

        assertTrue("挂起进程应超时", result.timedOut)
        assertTrue("超时后应调用 terminate 强杀", terminateCalled.get())
        assertTrue("应在超时附近返回（预期约 2 秒，实际 ${elapsedMs}ms）", elapsedMs < 15_000L)

        val deadline = System.currentTimeMillis() + 3_000L
        while (process.isAlive && System.currentTimeMillis() < deadline) {
            Thread.sleep(50)
        }
        assertFalse("destroyForcibly 后进程应已终止", process.isAlive)
    }
}
