package com.lin.hippyagent.core.skill.config

import com.lin.hippyagent.core.skill.SkillConfig
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import javax.crypto.BadPaddingException

class SkillConfigFallbackTest {

    @Test
    fun `加密失败时不写明文且原文件不变`() {
        val dir = Files.createTempDirectory("skill-cfg").toFile()
        val manager = SkillConfigManager(dir)
        assertTrue(manager.save(SkillConfig("s1")).isSuccess)
        val configFile = File(dir, "_config/s1.json")
        val before = configFile.readBytes()

        val broken = SkillConfigManager(
            dir,
            cipherProvider = { throw BadPaddingException("injected cipher failure") }
        )

        val result = broken.saveSecret("s1", "token", "plain-secret-value")

        assertTrue("加密失败必须返回失败", result.isFailure)
        assertTrue("应为 SecurityException", result.exceptionOrNull() is SecurityException)
        assertArrayEquals("原文件字节必须保持不变", before, configFile.readBytes())
        assertFalse("配置里不得出现明文", configFile.readText().contains("plain-secret-value"))
        dir.deleteRecursively()
    }

    @Test
    fun `正常加密后 getSecret 可还原`() {
        val dir = Files.createTempDirectory("skill-cfg-ok").toFile()
        val manager = SkillConfigManager(dir)

        assertTrue(manager.saveSecret("s1", "token", "v-123").isSuccess)

        assertFalse("落盘内容不应是明文", File(dir, "_config/s1.json").readText().contains("v-123"))
        org.junit.Assert.assertEquals("v-123", manager.getSecret("s1", "token"))
        dir.deleteRecursively()
    }
}
