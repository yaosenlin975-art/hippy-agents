package com.lin.hippyagent.core.plugin

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginNameGuardTest {

    @Test
    fun `带路径分隔符或上跳的插件名被拒绝`() {
        listOf("../x", "a/b", "a\\b", "..", "", "name with space", "插件").forEach {
            assertFalse("应拒绝插件名: '$it'", isValidPluginName(it))
        }
    }

    @Test
    fun `常规插件名通过`() {
        listOf("sample_plugin", "my-plugin", "Plugin01").forEach {
            assertTrue("应允许插件名: '$it'", isValidPluginName(it))
        }
    }

    @Test
    fun `savePlugin 与 deletePlugin 都经过插件名校验`() {
        val source = java.io.File(
            "src/main/kotlin/com/lin/hippyagent/core/plugin/PluginManager.kt"
        ).takeIf { it.exists() } ?: java.io.File(
            "app/src/main/kotlin/com/lin/hippyagent/core/plugin/PluginManager.kt"
        )
        val text = source.readText()
        assertTrue("savePlugin 必须走 pluginFile", text.contains("val file = pluginFile(manifest.name)"))
        assertTrue("deletePlugin 必须走 pluginFile", text.contains("val file = pluginFile(name)"))
        assertTrue("pluginFile 必须校验名字", text.contains("require(isValidPluginName(name))"))
    }
}
