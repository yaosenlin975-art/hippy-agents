package com.lin.hippyagent.core.tools.builtin

import android.content.Context
import com.lin.hippyagent.core.tools.ToolContext
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * 文件工具：相对路径重定向进工作区前必须做越界校验；写入失败（rename 失败）必须报错并清理 .tmp。
 */
class FileToolsPathTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun androidContext(): Context {
        val context = mockk<Context>()
        every { context.cacheDir } returns tmp.newFolder("cache")
        return context
    }

    @Test
    fun `write redirects normal relative path into workspace`() = runBlocking {
        val workspace = tmp.newFolder("ws")

        val result = WriteFileTool(androidContext()).execute(
            ToolContext(workspace = workspace),
            mapOf("file_path" to "notes/a.txt", "content" to "hello")
        )

        assertTrue(result.success)
        assertEquals("hello", File(workspace, "notes/a.txt").readText())
    }

    @Test
    fun `write rejects relative path escaping workspace`() = runBlocking {
        val workspace = tmp.newFolder("ws")
        val escapeName = "escape_${System.nanoTime()}.txt"
        val outside = File(workspace, "../../$escapeName")

        val result = WriteFileTool(androidContext()).execute(
            ToolContext(workspace = workspace),
            mapOf("file_path" to "../../$escapeName", "content" to "pwn")
        )

        assertFalse(result.success)
        assertFalse(outside.exists())
    }

    @Test
    fun `write failure cleans temp file when rename does not replace target`() = runBlocking {
        val target = File(tmp.newFolder("t"), "existing.txt").apply { writeText("old") }

        val result = WriteFileTool(androidContext()).execute(
            mapOf("file_path" to target.absolutePath, "content" to "new")
        )

        // 平台允许 rename 覆盖已存在文件时（POSIX）该分支不可达，跳过而不是伪造失败
        assumeTrue("rename replaces existing file on this platform", !result.success)
        assertFalse(File("${target.absolutePath}.tmp").exists())
        assertEquals("old", target.readText())
    }
}
