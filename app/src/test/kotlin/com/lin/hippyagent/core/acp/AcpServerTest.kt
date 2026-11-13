package com.lin.hippyagent.core.acp

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.Socket

class AcpServerTest {

    private val agents = listOf(
        AcpAgentInfo(agentId = "agent-1", name = "测试智能体", enabled = true),
        AcpAgentInfo(agentId = "agent-2", name = "已停用", enabled = false)
    )

    private fun server(
        chat: suspend (String, String) -> Result<String> = { _, message -> Result.success("echo:$message") }
    ) = AcpServer(
        agentsProvider = { agents },
        chatHandler = chat,
        bindAddress = AcpServer.LOOPBACK_ADDRESS
    )

    private fun request(port: Int, raw: String): String =
        Socket().use { socket ->
            socket.connect(InetSocketAddress(AcpServer.LOOPBACK_ADDRESS, port), 2_000)
            socket.soTimeout = 5_000
            val writer = OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8)
            val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
            writer.write(raw + "\n")
            writer.flush()
            reader.readLine()
        }

    @Test
    fun `server binds port and answers agent list status chat`() = runBlocking<Unit> {
        val server = server()
        val port = server.start(0).getOrThrow()

        assertTrue(port > 0)
        assertTrue(server.isRunning)
        assertTrue(server.probe())

        val list = request(port, """{"jsonrpc":"2.0","method":"agent/list","id":"1","params":{}}""")
        assertTrue(list.contains("\"agent-1\""))
        assertTrue(list.contains("\"测试智能体\""))

        val status = request(port, """{"jsonrpc":"2.0","method":"agent/status","id":"2","params":{}}""")
        assertTrue(status.contains("\"running\":true"))
        assertTrue(status.contains("\"port\":$port"))

        val chat = request(
            port,
            """{"jsonrpc":"2.0","method":"agent/chat","id":"3","params":{"agent_id":"agent-1","message":"hi"}}"""
        )
        assertTrue(chat.contains("echo:hi"))
        assertTrue(chat.contains("\"agent_id\":\"agent-1\""))

        server.stop()
        assertFalse(server.isRunning)
        assertFalse(server.probe())
    }

    @Test
    fun `unknown method missing params and disabled agent return jsonrpc errors`() = runBlocking<Unit> {
        val server = server()
        val port = server.start(0).getOrThrow()
        try {
            val unknown = request(port, """{"jsonrpc":"2.0","method":"agent/nope","id":"1"}""")
            assertTrue(unknown.contains("-32601"))

            val missing = request(port, """{"jsonrpc":"2.0","method":"agent/chat","id":"2","params":{}}""")
            assertTrue(missing.contains("-32602"))

            val disabled = request(
                port,
                """{"jsonrpc":"2.0","method":"agent/chat","id":"3","params":{"agent_id":"agent-2","message":"hi"}}"""
            )
            assertTrue(disabled.contains("-32002"))

            val parseError = request(port, """not-json""")
            assertTrue(parseError.contains("-32700"))
        } finally {
            server.stop()
        }
    }

    @Test
    fun `chat failure surfaces handler error`() = runBlocking<Unit> {
        val server = server(chat = { _, _ -> Result.failure(IllegalStateException("模型未配置")) })
        val port = server.start(0).getOrThrow()
        try {
            val response = request(
                port,
                """{"jsonrpc":"2.0","method":"agent/chat","id":"1","params":{"agent_id":"agent-1","message":"hi"}}"""
            )
            assertTrue(response.contains("-32000"))
            assertTrue(response.contains("模型未配置"))
        } finally {
            server.stop()
        }
    }

    @Test
    fun `bound port is reported and start is idempotent`() = runBlocking<Unit> {
        val server = server()
        val port = server.start(0).getOrThrow()
        try {
            val again = server.start(1234).getOrThrow()
            assertEquals(port, again)
            assertEquals(port, server.boundPort)
        } finally {
            server.stop()
        }
        assertEquals(0, server.boundPort)
    }
}
