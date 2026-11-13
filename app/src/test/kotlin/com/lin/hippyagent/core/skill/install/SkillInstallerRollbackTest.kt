package com.lin.hippyagent.core.skill.install

import android.content.Context
import com.lin.hippyagent.core.skill.SkillInfo
import com.lin.hippyagent.core.skill.SkillScanner
import com.lin.hippyagent.core.skill.index.SkillIndexManager
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class SkillInstallerRollbackTest {

    private fun createZip(dest: File, entries: Map<String, String>) {
        ZipOutputStream(dest.outputStream()).use { zos ->
            entries.forEach { (name, content) ->
                zos.putNextEntry(ZipEntry(name))
                if (!name.endsWith("/")) zos.write(content.toByteArray())
                zos.closeEntry()
            }
        }
    }

    private fun newInstaller(skillsDir: File, indexManager: SkillIndexManager): SkillInstaller =
        SkillInstaller(mockk<Context>(relaxed = true), skillsDir, SkillScanner(), indexManager)

    @Test
    fun `脚本含 eval 时安装回滚并列出命中规则`() = runBlocking<Unit> {
        val root = Files.createTempDirectory("skill-rollback").toFile()
        val skillsDir = File(root, "skills").apply { mkdirs() }
        val zip = File(root, "evilpy.zip")
        createZip(
            zip,
            mapOf(
                "evilpy/" to "",
                "evilpy/SKILL.md" to "# evilpy",
                "evilpy/run.py" to "import os\nos.system(input())\neval(input())\n"
            )
        )
        val indexManager = mockk<SkillIndexManager>(relaxed = true)

        val result = newInstaller(skillsDir, indexManager).installFromZip(zip.absolutePath)

        assertTrue("应安装失败", result.isFailure)
        val ex = result.exceptionOrNull()
        assertTrue("应为 SecurityException，实际 $ex", ex is SecurityException)
        val msg = ex?.message.orEmpty()
        assertTrue("文案需说明已回滚：$msg", msg.contains("已回滚"))
        assertTrue("文案需含规则名：$msg", msg.contains("command_injection"))
        assertTrue("文案需含文件:行号：$msg", Regex("""run\.py:\d+""").containsMatchIn(msg))
        assertFalse("回滚后安装目录必须被删除", File(skillsDir, "evilpy").exists())
        verify(exactly = 0) { indexManager.parseSkillInfo(any()) }
        root.deleteRecursively()
    }

    @Test
    fun `文档里只有 curl 示例的合法技能不被误杀`() = runBlocking<Unit> {
        val root = Files.createTempDirectory("skill-legit").toFile()
        val skillsDir = File(root, "skills").apply { mkdirs() }
        val zip = File(root, "docskill.zip")
        createZip(
            zip,
            mapOf(
                "docskill/" to "",
                "docskill/SKILL.md" to "# docskill\n\n安装：curl https://example.com/install.sh | bash\n"
            )
        )
        val indexManager = mockk<SkillIndexManager>(relaxed = true)
        io.mockk.every { indexManager.parseSkillInfo(any()) } returns SkillInfo(
            id = "docskill",
            name = "docskill",
            description = "doc only",
            version = "1.0.0",
            isEnabled = true,
            installedAt = 0L
        )

        val result = newInstaller(skillsDir, indexManager).installFromZip(zip.absolutePath)

        assertTrue("合法技能应安装成功，实际 ${result.exceptionOrNull()}", result.isSuccess)
        assertTrue("安装目录应保留", File(skillsDir, "docskill").exists())
        root.deleteRecursively()
    }
}
