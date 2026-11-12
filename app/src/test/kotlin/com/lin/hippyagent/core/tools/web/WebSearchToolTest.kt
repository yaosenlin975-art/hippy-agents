package com.lin.hippyagent.core.tools.web

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * WebSearchTool 离线测试：搜索解析依赖真实网络（私有 OkHttpClient，未做注入点），
 * 单测只覆盖工具定义与参数缺失分支，未发任何外网请求。
 */
class WebSearchToolTest {

    private val tool = WebSearchTool()

    @Test
    fun `工具定义声明查询与数量两个参数`() {
        val definition = tool.definition

        assertEquals("web_search", definition.name)
        assertEquals(setOf("query", "count"), definition.parameters.keys)
        assertTrue(definition.parameters.getValue("query").required)
        assertEquals("string", definition.parameters.getValue("query").type)
        assertFalse(definition.parameters.getValue("count").required)
        assertEquals("integer", definition.parameters.getValue("count").type)
    }

    @Test
    fun `缺少 query 时抛参数异常`() {
        val error = assertThrows(IllegalArgumentException::class.java) {
            runBlocking { tool.execute(mapOf("count" to "3")) }
        }
        assertTrue(error.message!!.contains("Missing required argument: query"))
    }

    @Test
    fun `query 为空串时同样抛参数异常`() {
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { tool.execute(mapOf("query" to "")) }
        }
    }
}
