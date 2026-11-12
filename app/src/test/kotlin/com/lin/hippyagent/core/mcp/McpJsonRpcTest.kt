package com.lin.hippyagent.core.mcp

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Test

class McpJsonRpcTest {

    // buildJsonRpcRequest / mapToJsonElement 定义在 MCPClient 上（仅其 callTool/listTools 使用）
    private val client = MCPClient(name = "ut", transport = "stdio", config = emptyMap())

    @Test
    fun `换行反斜杠中文与控制字符参数序列化后仍可解析`() {
        val arguments = mapOf<String, Any>(
            "text" to "line1\nline2\ttab",
            "path" to "C:\\tmp\\x",
            "quote" to "say \"hi\"",
            "cn" to "中文参数",
            "count" to 3,
            "flag" to true,
            "list" to listOf("a\nb", "c"),
            "nested" to mapOf("k" to "v\"q")
        )

        val json = client.buildJsonRpcRequest(
            id = 7,
            method = "tools/call",
            params = buildJsonObject {
                put("name", "echo\n\"tool\"")
                put("arguments", client.mapToJsonElement(arguments))
            }
        )

        val root = Json.parseToJsonElement(json).jsonObject
        assertEquals("2.0", root["jsonrpc"]!!.jsonPrimitive.content)
        assertEquals(7, root["id"]!!.jsonPrimitive.int)
        assertEquals("tools/call", root["method"]!!.jsonPrimitive.content)

        val params = root["params"]!!.jsonObject
        assertEquals("echo\n\"tool\"", params["name"]!!.jsonPrimitive.content)

        val args = params["arguments"]!!.jsonObject
        assertEquals("line1\nline2\ttab", args["text"]!!.jsonPrimitive.content)
        assertEquals("C:\\tmp\\x", args["path"]!!.jsonPrimitive.content)
        assertEquals("say \"hi\"", args["quote"]!!.jsonPrimitive.content)
        assertEquals("中文参数", args["cn"]!!.jsonPrimitive.content)
        assertEquals(3, args["count"]!!.jsonPrimitive.int)
        assertEquals("a\nb", args["list"]!!.jsonArray[0].jsonPrimitive.content)
        assertEquals("v\"q", args["nested"]!!.jsonObject["k"]!!.jsonPrimitive.content)
    }
}
