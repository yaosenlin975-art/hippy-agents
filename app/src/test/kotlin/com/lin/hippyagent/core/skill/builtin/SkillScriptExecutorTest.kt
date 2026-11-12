package com.lin.hippyagent.core.skill.builtin

import android.content.Context
import com.lin.hippyagent.core.linux.LinuxManager
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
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
 * 技能脚本：宿主路径必须换成容器挂载路径 /mnt/skills，参数必须整体单引号转义。
 */
class SkillScriptExecutorTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun setup(): Triple<SkillScriptExecutor, LinuxManager, File> {
        val filesDir = tmp.newFolder("files")
        val context = mockk<Context>()
        every { context.filesDir } returns filesDir
        val manager = mockk<LinuxManager>()
        every { manager.isReady } returns MutableStateFlow(true)
        coEvery { manager.exec(any(), any()) } returns Pair(0, "ok")
        val script = File(filesDir, "skills/docx/scripts/handler.py")
        script.parentFile.mkdirs()
        script.writeText("print('hi')")
        return Triple(SkillScriptExecutor(context, manager), manager, filesDir)
    }

    @Test
    fun `script and args use container path with full quoting`() = runBlocking {
        val (executor, manager, filesDir) = setup()
        val command = slot<String>()
        coEvery { manager.exec(capture(command), any()) } returns Pair(0, "ok")

        val result = executor.executeScript("docx", "handler.py", listOf("$(id)", "`id`", "a b"))

        assertTrue(result.isSuccess)
        assertEquals("ok", result.getOrNull())
        val cmd = command.captured
        assertTrue(cmd, cmd.contains("'/mnt/skills/docx/scripts/handler.py'"))
        assertTrue(cmd, cmd.contains("'$(id)'"))
        assertTrue(cmd, cmd.contains("'`id`'"))
        assertTrue(cmd, cmd.contains("'a b'"))
        assertFalse(cmd, cmd.contains(filesDir.absolutePath))
    }

    @Test
    fun `path traversal in skill id is rejected before exec`() = runBlocking {
        val (executor, manager, _) = setup()

        val result = executor.executeScript("../../..", "handler.py")

        assertTrue(result.isFailure)
        coVerify(exactly = 0) { manager.exec(any(), any()) }
    }

    @Test
    fun `missing script reports failure without exec`() = runBlocking {
        val (executor, manager, _) = setup()

        val result = executor.executeScript("docx", "missing.py")

        assertTrue(result.isFailure)
        coVerify(exactly = 0) { manager.exec(any(), any()) }
    }

    @Test
    fun `shell quote escapes single quotes and keeps payload literal`() {
        assertEquals("'$(id)'", SkillScriptExecutor.shellQuote("$(id)"))
        assertEquals("'a'\\''b'", SkillScriptExecutor.shellQuote("a'b"))
    }
}
