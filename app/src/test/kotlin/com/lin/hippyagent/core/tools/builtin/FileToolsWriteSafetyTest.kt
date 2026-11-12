package com.lin.hippyagent.core.tools.builtin

import android.content.Context
import com.lin.hippyagent.core.tools.ToolContext
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * 文件写入安全（移植 deepseek-harness fs-observation-policy + opencode edit）：
 * 未读拒绝、版本变化拒绝、归一化命中、CRLF/BOM 保留、diff 增删计数可复算。
 */
class FileToolsWriteSafetyTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun androidContext(): Context {
        val context = mockk<Context>()
        every { context.cacheDir } returns tmp.newFolder("cache")
        return context
    }

    private fun ctx(workspace: File, session: String) =
        ToolContext(sessionId = session, workspace = workspace)

    private fun uniqueSession() = "test-${System.nanoTime()}"

    @Test
    fun `write existing file without read is rejected`() = runBlocking {
        val workspace = tmp.newFolder("w1")
        val file = File(workspace, "existing.txt").apply { writeText("old") }

        val result = WriteFileTool(androidContext()).execute(
            ctx(workspace, uniqueSession()),
            mapOf("file_path" to file.absolutePath, "content" to "new")
        )

        assertFalse(result.success)
        assertTrue(result.error!!.startsWith("FS_NOT_OBSERVED"))
        assertEquals("old", file.readText())
    }

    @Test
    fun `write existing file after read succeeds`() = runBlocking {
        val workspace = tmp.newFolder("w2")
        val file = File(workspace, "existing.txt").apply { writeText("old") }
        val toolContext = ctx(workspace, uniqueSession())

        ReadFileTool().execute(toolContext, mapOf("file_path" to file.absolutePath))
        val result = WriteFileTool(androidContext()).execute(
            toolContext,
            mapOf("file_path" to file.absolutePath, "content" to "new")
        )

        assertTrue(result.error ?: "", result.success)
        assertEquals("new", file.readText())
    }

    @Test
    fun `write after external change is rejected with version summary`() = runBlocking {
        val workspace = tmp.newFolder("w3")
        val file = File(workspace, "existing.txt").apply { writeText("old") }
        val toolContext = ctx(workspace, uniqueSession())

        ReadFileTool().execute(toolContext, mapOf("file_path" to file.absolutePath))
        file.writeText("changed by another agent")

        val result = WriteFileTool(androidContext()).execute(
            toolContext,
            mapOf("file_path" to file.absolutePath, "content" to "pwn")
        )

        assertFalse(result.success)
        assertTrue(result.error!!.startsWith("FILE_CHANGED"))
        assertTrue(result.error!!.contains("size="))
        assertEquals("changed by another agent", file.readText())
    }

    @Test
    fun `edit without read is rejected`() = runBlocking {
        val workspace = tmp.newFolder("w4")
        val file = File(workspace, "code.txt").apply { writeText("hello world") }

        val result = EditFileTool().execute(
            ctx(workspace, uniqueSession()),
            mapOf("file_path" to file.absolutePath, "old_text" to "hello", "new_text" to "hi")
        )

        assertFalse(result.success)
        assertTrue(result.error!!.startsWith("FS_NOT_OBSERVED"))
        assertEquals("hello world", file.readText())
    }

    @Test
    fun `edit matches typographic quotes nbsp and trailing spaces`() = runBlocking {
        val workspace = tmp.newFolder("w5")
        val file = File(workspace, "code.txt").apply {
            writeText("val msg = \u201Chi\u201D\nline with spaces   \nend")
        }
        val toolContext = ctx(workspace, uniqueSession())
        ReadFileTool().execute(toolContext, mapOf("file_path" to file.absolutePath))

        // 1) 弯引号归一
        val quotes = EditFileTool().execute(
            toolContext,
            mapOf("file_path" to file.absolutePath, "old_text" to "val msg = \"hi\"", "new_text" to "val msg = \"bye\"")
        )
        assertTrue(quotes.error ?: "", quotes.success)
        assertTrue(quotes.output!!.contains("匹配层级 NORMALIZED"))
        assertEquals("val msg = \"bye\"\nline with spaces   \nend", file.readText())

        // 2) 逐行 trimEnd（读后重新观察版本）
        ReadFileTool().execute(toolContext, mapOf("file_path" to file.absolutePath))
        val trimEnd = EditFileTool().execute(
            toolContext,
            mapOf("file_path" to file.absolutePath, "old_text" to "line with spaces\nend", "new_text" to "line\ntail")
        )
        assertTrue(trimEnd.error ?: "", trimEnd.success)
        assertTrue(trimEnd.output!!.contains("匹配层级 LINE_TRIM_END"))
        assertEquals("val msg = \"bye\"\nline\ntail", file.readText())
    }

    @Test
    fun `edit diff counts are reproducible and match applied replacement`() = runBlocking {
        val workspace = tmp.newFolder("w6")
        val file = File(workspace, "code.txt").apply { writeText("a\nb\nc") }
        val toolContext = ctx(workspace, uniqueSession())
        ReadFileTool().execute(toolContext, mapOf("file_path" to file.absolutePath))

        val result = EditFileTool().execute(
            toolContext,
            mapOf("file_path" to file.absolutePath, "old_text" to "a\nb", "new_text" to "a\nB1\nB2")
        )

        assertTrue(result.error ?: "", result.success)
        val output = result.output!!
        // 增删计数：老区域 2 行，新区域 3 行
        assertTrue(output.contains("+3 -2"))
        assertEquals(3, output.lines().count { it.startsWith("+ ") })
        assertEquals(2, output.lines().count { it.startsWith("- ") })
        assertTrue(output.contains("@@ -1,2 +1,3 @@"))
        assertEquals("a\nB1\nB2\nc", file.readText())
    }

    @Test
    fun `edit preserves bom and crlf line endings`() = runBlocking {
        val workspace = tmp.newFolder("w7")
        val file = File(workspace, "code.txt")
        file.writeBytes(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "line1\r\nline2\r\n".toByteArray())

        val toolContext = ctx(workspace, uniqueSession())
        ReadFileTool().execute(toolContext, mapOf("file_path" to file.absolutePath))
        val result = EditFileTool().execute(
            toolContext,
            mapOf("file_path" to file.absolutePath, "old_text" to "line2", "new_text" to "line2b\nline2c")
        )

        assertTrue(result.error ?: "", result.success)
        val bytes = file.readBytes()
        assertEquals(0xEF.toByte(), bytes[0])
        assertEquals(0xBB.toByte(), bytes[1])
        assertEquals(0xBF.toByte(), bytes[2])
        val text = String(bytes, Charsets.UTF_8)
        assertEquals("\uFEFFline1\r\nline2b\r\nline2c\r\n", text)
        // 不允许出现裸 LF
        assertFalse(Regex("(?<!\r)\n").containsMatchIn(text))
    }
}
