package com.lin.hippyagent.core.tools.web

import android.content.Context
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * WebFetchTool 离线测试：只覆盖参数校验 / SSRF 拦截 / 元数据，
 * 正常抓取路径依赖真实网络，不在单测覆盖范围内（未发任何外网请求）。
 */
class WebFetchToolTest {

    private val tool = WebFetchTool(mockk<Context>(relaxed = true))

    @Test
    fun `工具定义声明三个参数`() {
        val definition = tool.definition

        assertEquals("web_fetch", definition.name)
        assertEquals(setOf("url", "render_js", "extract_links"), definition.parameters.keys)
        assertTrue(definition.parameters.getValue("url").required)
        assertEquals("string", definition.parameters.getValue("url").type)
        assertFalse(definition.parameters.getValue("render_js").required)
        assertEquals("false", definition.parameters.getValue("render_js").defaultValue)
        assertFalse(definition.parameters.getValue("extract_links").required)
        assertEquals("false", definition.parameters.getValue("extract_links").defaultValue)
    }

    @Test
    fun `缺少 url 时抛参数异常`() {
        val error = assertThrows(IllegalArgumentException::class.java) {
            kotlinx.coroutines.runBlocking { tool.execute(emptyMap()) }
        }
        assertTrue(error.message!!.contains("Missing required argument: url"))
    }

    @Test
    fun `非 http https 协议直接拒绝`() = runTest {
        val result = tool.execute(mapOf("url" to "ftp://example.com/file", "callId" to "c1"))

        assertFalse(result.success)
        assertEquals("c1", result.callId)
        assertEquals("URL must start with http:// or https://", result.error)
    }

    @Test
    fun `render_js 路径拦截回环地址`() = runTest {
        val result = tool.execute(
            mapOf("url" to "http://127.0.0.1:8080/admin", "render_js" to "true", "callId" to "c2")
        )

        assertFalse(result.success)
        assertEquals("c2", result.callId)
        assertTrue(result.error!!.startsWith("URL 安全检查失败"))
        assertTrue(result.error!!.contains("127.0.0.1"))
    }

    @Test
    fun `render_js 路径拦截云元数据地址`() = runTest {
        val result = tool.execute(mapOf("url" to "http://169.254.169.254/latest/meta-data", "render_js" to "true"))

        assertFalse(result.success)
        assertTrue(result.error!!.contains("拦截域名: 169.254.169.254"))
    }

    @Test
    fun `轻量 HTTP 路径在首跳也做 SSRF 检查`() = runTest {
        val result = tool.execute(mapOf("url" to "http://127.0.0.1/"))

        assertFalse(result.success)
        assertTrue(result.error!!.startsWith("URL 安全检查失败"))
    }

    @Test
    fun `内网域名在轻量路径同样被拦截`() = runTest {
        val result = tool.execute(mapOf("url" to "http://printer.local/status"))

        assertFalse(result.success)
        assertTrue(result.error!!.contains("拦截域名: printer.local"))
    }
}
