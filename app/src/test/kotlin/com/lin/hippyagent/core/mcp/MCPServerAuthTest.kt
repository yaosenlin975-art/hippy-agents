package com.lin.hippyagent.core.mcp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ServerSocket

class MCPServerAuthTest {

    @Test
    fun `generated tokens are 64 hex chars and unique`() {
        val first = MCPServer.generateToken()
        val second = MCPServer.generateToken()

        assertEquals(64, first.length)
        assertTrue(first, first.matches(Regex("[0-9a-f]{64}")))
        assertNotEquals(first, second)
    }

    @Test
    fun `start publishes token and stop clears it`() {
        val port = ServerSocket(0).use { it.localPort }
        val server = MCPServer(emptyMap(), port)

        val started = server.start()

        assertTrue(started.isSuccess)
        assertNotNull(server.authToken)
        assertEquals(64, server.authToken!!.length)

        server.stop()
        assertNull(server.authToken)
    }
}
