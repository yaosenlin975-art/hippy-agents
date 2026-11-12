package com.lin.hippyagent.core.linux.tools

import android.content.Context
import com.lin.hippyagent.core.linux.LinuxManager
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * file_transfer 的 guest 路径（容器视角 /mnt/shared/...）落到宿主 sharedDir 前必须做越界校验。
 */
class FileTransferToolPathTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun tool(sharedDir: File): FileTransferTool {
        val manager = mockk<LinuxManager>()
        every { manager.isReady } returns MutableStateFlow(true)
        every { manager.getSharedPath() } returns sharedDir.absolutePath
        return FileTransferTool(mockk<Context>(), manager)
    }

    @Test
    fun `push normal path writes into shared dir`() = runBlocking {
        val shared = tmp.newFolder("shared")
        val source = File(tmp.root, "src.txt").apply { writeText("data") }

        val result = tool(shared).execute(
            mapOf("action" to "push", "source" to source.absolutePath, "destination" to "/docs/a.txt")
        )

        assertTrue(result.success)
        assertEquals("data", File(shared, "docs/a.txt").readText())
    }

    @Test
    fun `push rejects destination escaping shared dir`() = runBlocking {
        val shared = tmp.newFolder("shared")
        val source = File(tmp.root, "src.txt").apply { writeText("data") }

        val result = tool(shared).execute(
            mapOf("action" to "push", "source" to source.absolutePath, "destination" to "/../escape.txt")
        )

        assertFalse(result.success)
        assertFalse(File(tmp.root, "escape.txt").exists())
    }

    @Test
    fun `pull rejects source escaping shared dir`() = runBlocking {
        val shared = tmp.newFolder("shared")
        File(tmp.root, "secret.txt").writeText("secret")

        val result = tool(shared).execute(
            mapOf("action" to "pull", "source" to "/../secret.txt")
        )

        assertFalse(result.success)
    }
}
