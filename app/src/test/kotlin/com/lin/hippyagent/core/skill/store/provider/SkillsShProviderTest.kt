package com.lin.hippyagent.core.skill.store.provider

import com.lin.hippyagent.core.linux.LinuxManager
import com.lin.hippyagent.core.skill.store.SkillSource
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class SkillsShProviderTest {
    private lateinit var linuxManager: LinuxManager
    private lateinit var provider: SkillsShProvider

    @Before
    fun setup() {
        linuxManager = mockk(relaxed = true)
        provider = SkillsShProvider(linuxManager)
    }

    @Test
    fun `parseText returns items from valid output`() {
        val text = """
            owner/repo@skill-name 150 installs
            another/user@another-skill 42 installs
        """.trimIndent()
        val result = provider.parseText(text)
        assertEquals(2, result.size)
        assertEquals("owner/repo@skill-name", result[0].identifier)
        assertEquals("skill-name", result[0].name)
        assertEquals("owner", result[0].author)
        assertEquals(150L, result[0].installCount)
        assertEquals(SkillSource.SKILLS_SH, result[0].source)
        assertEquals("another/user@another-skill", result[1].identifier)
        assertEquals(42L, result[1].installCount)
    }

    @Test
    fun `parseText returns empty list for empty input`() {
        val result = provider.parseText("")
        assertTrue(result.isEmpty())
    }

    @Test
    fun `parseText ignores non-matching lines`() {
        val text = "some random text\nno match here"
        val result = provider.parseText(text)
        assertTrue(result.isEmpty())
    }

    @Test
    fun `parseText handles singular install`() {
        val text = "owner/repo@skill 1 installs"
        val result = provider.parseText(text)
        assertEquals(1, result.size)
        assertEquals(1L, result[0].installCount)
    }

    @Test
    fun `parseText mixes matching and non-matching lines`() {
        val text = """
            header line
            owner/repo@skill 10 installs
            separator
            another/user@other 5 installs
            footer
        """.trimIndent()
        val result = provider.parseText(text)
        assertEquals(2, result.size)
        assertEquals("owner/repo@skill", result[0].identifier)
        assertEquals("another/user@other", result[1].identifier)
    }

    @Test
    fun `parseText defaults installCount to 0 when not parseable`() {
        val text = "owner/repo@skill NaN installs"
        val result = provider.parseText(text)
        assertTrue(result.isEmpty())
    }

    @Test
    fun `parseText generates correct installCommand`() {
        val text = "owner/repo@my-skill 10 installs"
        val result = provider.parseText(text)
        assertEquals(1, result.size)
        assertTrue(result[0].installCommand.contains("owner/repo@my-skill"))
    }

    @Test
    fun `buildInstallCommand selects sub skill with documented -s flag`() {
        val cmd = provider.buildInstallCommand("owner/repo@my-skill")
        assertTrue(cmd.contains("skills add"))
        assertTrue(cmd.contains("owner/repo"))
        assertTrue(cmd.contains("-s"))
        assertTrue(cmd.contains("my-skill"))
        assertTrue(cmd.contains("-g"))
        assertFalse("子技能名不应再拼进 @ 形式", cmd.contains("@my-skill"))
    }

    @Test
    fun `buildInstallCommand omits -s when identifier has no sub skill`() {
        val cmd = provider.buildInstallCommand("owner/repo")
        assertFalse(cmd.contains(" -s "))
        assertTrue(cmd.contains("skills add"))
        assertTrue(cmd.contains("owner/repo"))
    }

    @Test
    fun `install failure keeps head and tail instead of 200 char truncation`() = runBlocking {
        val output = buildString {
            appendLine("HEAD-MARKER: cloning owner/repo")
            repeat(200) { appendLine("progress line $it") }
            appendLine("TAIL-MARKER: [SKILLS_GIT_CLONE_TIMEOUT]")
        }
        coEvery { linuxManager.exec(any(), any()) } returns Pair(1, output)

        val error = provider.install("owner/repo@skill").exceptionOrNull()
        assertNotNull("失败必须抛出可诊断异常", error)
        val msg = error!!.message.orEmpty()
        assertTrue("信息不应被截断到 200 字符，实际 ${msg.length}", msg.length > 200)
        assertTrue("应保留输出首部关键行", msg.contains("HEAD-MARKER"))
        assertTrue("应保留输出尾部关键行", msg.contains("TAIL-MARKER"))
        assertTrue("中间省略需有提示", msg.contains("省略"))
    }

    @Test
    fun `install timeout reports timeout seconds instead of empty message`() = runBlocking {
        coEvery { linuxManager.exec(any(), any()) } returns Pair(-2, "")

        val msg = provider.install("owner/repo@skill").exceptionOrNull()?.message.orEmpty()
        assertTrue("应说明超时秒数，实际：$msg", msg.contains("超时 180s"))
        assertTrue("应给出网络/克隆超时指引", msg.contains("SKILLS_CLONE_TIMEOUT_MS"))
    }

    @Test
    fun `install failure with old node engine gives upgrade guidance`() = runBlocking {
        coEvery { linuxManager.exec(any(), any()) } returns
            Pair(1, "Unsupported engine: required node >=22.20.0")

        val msg = provider.install("owner/repo@skill").exceptionOrNull()?.message.orEmpty()
        assertTrue("应指出 Node 版本过低，实际：$msg", msg.contains("Node.js 版本过低"))
        assertTrue("应给出 Node 22 升级指引", msg.contains("Node 22"))
    }
}
