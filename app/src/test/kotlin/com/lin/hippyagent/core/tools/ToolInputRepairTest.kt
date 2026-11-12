package com.lin.hippyagent.core.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 工具入参容错修复：双重编码 / 单引号 / 尾逗号 / 裸键 / 代码围栏 / schema 类型归一。
 */
class ToolInputRepairTest {

    private val definition = ToolDefinition(
        name = "demo",
        description = "demo tool",
        parameters = mapOf(
            "path" to ToolParameter("path", "string", ""),
            "max" to ToolParameter("max", "integer", ""),
            "flag" to ToolParameter("flag", "boolean", "")
        )
    )

    @Test
    fun `plain json keeps types`() {
        val args = ToolInputRepair.parse("""{"path":"/a","max":5,"flag":true}""", definition)

        assertEquals("/a", args["path"])
        assertEquals(5L, args["max"])
        assertEquals(true, args["flag"])
    }

    @Test
    fun `double encoded payload is unwrapped`() {
        val encoded = "\"{\\\"path\\\":\\\"/a\\\",\\\"max\\\":3}\""
        val args = ToolInputRepair.parse(encoded, definition)

        assertEquals("/a", args["path"])
        assertEquals(3L, args["max"])
    }

    @Test
    fun `markdown fenced payload is unwrapped`() {
        val fenced = "```json\n{\"path\":\"/a\"}\n```"
        val args = ToolInputRepair.parse(fenced, definition)

        assertEquals("/a", args["path"])
    }

    @Test
    fun `single quotes trailing comma and bare keys are repaired`() {
        val args = ToolInputRepair.parse("{path: '/a', max: 3,}", definition)

        assertEquals("/a", args["path"])
        assertEquals(3L, args["max"])
    }

    @Test
    fun `single quoted value keeps embedded double quotes`() {
        val args = ToolInputRepair.parse("""{path: 'say "hi"'}""", definition)

        assertEquals("say \"hi\"", args["path"])
    }

    @Test
    fun `schema coerces string numbers and booleans`() {
        val args = ToolInputRepair.parse("""{"path":123,"max":"5","flag":"true"}""", definition)

        assertEquals("123", args["path"])
        assertEquals(5L, args["max"])
        assertEquals(true, args["flag"])
    }

    @Test
    fun `unrecoverable input degrades to empty map`() {
        assertTrue(ToolInputRepair.parse("not json at all", definition).isEmpty())
        assertTrue(ToolInputRepair.parse("[1,2,3]", definition).isEmpty())
        assertTrue(ToolInputRepair.parse("", definition).isEmpty())
    }
}
