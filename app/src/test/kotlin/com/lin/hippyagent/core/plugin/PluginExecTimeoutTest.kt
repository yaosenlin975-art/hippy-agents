package com.lin.hippyagent.core.plugin

import android.content.Context
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.util.concurrent.CountDownLatch

class PluginExecTimeoutTest {

    private class HangingProcess : Process() {
        private val released = CountDownLatch(1)

        override fun getOutputStream(): OutputStream = ByteArrayOutputStream()
        override fun getInputStream(): InputStream = ByteArrayInputStream(ByteArray(0))
        override fun getErrorStream(): InputStream = ByteArrayInputStream(ByteArray(0))

        override fun waitFor(): Int {
            released.await()
            return 137
        }

        override fun exitValue(): Int = 137

        override fun destroy() {
            released.countDown()
        }

        override fun destroyForcibly(): Process {
            released.countDown()
            return this
        }

        override fun isAlive(): Boolean = released.count > 0
    }

    @Test
    fun `子进程挂起时按超时返回失败而不是永久等待`() = runBlocking<Unit> {
        val cacheDir = Files.createTempDirectory("plugin-exec").toFile()
        val context = mockk<Context>(relaxed = true)
        every { context.cacheDir } returns cacheDir

        val executor = PluginScriptExecutor(
            context = context,
            timeoutMs = 300L,
            processFactory = { _, _ -> HangingProcess() }
        )

        val started = System.currentTimeMillis()
        val result = executor.execute("while(true){}", emptyMap(), "hang_tool")
        val elapsed = System.currentTimeMillis() - started

        assertFalse("超时必须判失败", result.success)
        assertTrue("错误信息应含 timed out，实际 ${result.error}", result.error.orEmpty().contains("timed out"))
        assertTrue("应在 1s 内返回超时，实际 ${elapsed}ms", elapsed < 1_000)
        cacheDir.deleteRecursively()
    }
}
