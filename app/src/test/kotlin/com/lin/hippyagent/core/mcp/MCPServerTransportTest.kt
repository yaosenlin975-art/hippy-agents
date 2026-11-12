package com.lin.hippyagent.core.mcp

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.URL

/**
 * MCP HTTP 传输层的鉴权、绑定与请求体约束。
 */
class MCPServerTransportTest {

    private val token = "test-token"
    private var port = 0
    private var transport: MCPServerTransport? = null

    private fun freePort(): Int = ServerSocket(0).use { it.localPort }

    @Before
    fun setUp() {
        port = freePort()
        transport = MCPServerTransport(
            port = port,
            requestHandler = { request ->
                buildJsonObject {
                    put("jsonrpc", "2.0")
                    put("id", request["id"]?.toString() ?: "null")
                    put("result", "ok")
                }
            },
            authToken = token
        )
        transport!!.startServer().getOrThrow()
    }

    @After
    fun tearDown() {
        transport?.stopServer()
        transport = null
    }

    private fun post(
        body: String,
        bearer: String?,
        contentType: String = "application/json",
        path: String = "/mcp"
    ): Pair<Int, String> {
        val conn = URL("http://127.0.0.1:$port$path").openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", contentType)
        bearer?.let { conn.setRequestProperty("Authorization", "Bearer $it") }
        conn.setFixedLengthStreamingMode(body.toByteArray().size)
        runCatching { conn.outputStream.use { it.write(body.toByteArray()) } }
        val code = conn.responseCode
        val stream = if (code < 400) conn.inputStream else conn.errorStream
        val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
        conn.disconnect()
        return code to text
    }

    @Test
    fun `request without token is rejected`() {
        val (code, _) = post("", null)
        assertEquals(401, code)
    }

    @Test
    fun `request with wrong token is rejected`() {
        val (code, _) = post("", "wrong-token")
        assertEquals(401, code)
    }

    @Test
    fun `request with valid token succeeds`() {
        val (code, body) = post("""{"jsonrpc":"2.0","id":1,"method":"ping"}""", token)
        assertEquals(200, code)
        assertTrue(body, body.contains("\"result\":\"ok\""))
    }

    @Test
    fun `non json content type is rejected`() {
        val (code, _) = post("""{"jsonrpc":"2.0","id":1,"method":"ping"}""", token, contentType = "text/plain")
        assertEquals(415, code)
    }

    @Test
    fun `non post method is rejected`() {
        val conn = URL("http://127.0.0.1:$port/mcp").openConnection() as HttpURLConnection
        conn.requestMethod = "GET"
        conn.setRequestProperty("Authorization", "Bearer $token")
        val code = conn.responseCode
        conn.disconnect()
        assertEquals(405, code)
    }

    @Test
    fun `unknown path is rejected`() {
        val (code, _) = post("""{"jsonrpc":"2.0","id":1,"method":"ping"}""", token, path = "/other")
        assertEquals(404, code)
    }

    @Test
    fun `oversized body is rejected`() {
        val smallPort = freePort()
        val small = MCPServerTransport(
            port = smallPort,
            requestHandler = { buildJsonObject { put("ok", true) } },
            authToken = token,
            maxBodyBytes = 8
        )
        small.startServer().getOrThrow()
        try {
            val conn = URL("http://127.0.0.1:$smallPort/mcp").openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("Authorization", "Bearer $token")
            val body = """{"jsonrpc":"2.0","method":"ping","padding":"0123456789"}"""
            conn.setFixedLengthStreamingMode(body.toByteArray().size)
            runCatching { conn.outputStream.use { it.write(body.toByteArray()) } }
            val code = conn.responseCode
            conn.disconnect()
            assertEquals(413, code)
        } finally {
            small.stopServer()
        }
    }

    @Test
    fun `default bind host is loopback`() {
        assertEquals("127.0.0.1", MCPServerTransport.LOOPBACK_HOST)
    }
}
