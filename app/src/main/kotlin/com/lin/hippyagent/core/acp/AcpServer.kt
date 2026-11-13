package com.lin.hippyagent.core.acp

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import timber.log.Timber
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

/** ACP 对外暴露的智能体摘要，字段与客户端 [DiscoveredAgent] 对齐。 */
data class AcpAgentInfo(
    val agentId: String,
    val name: String,
    val enabled: Boolean
)

/**
 * 真实 ACP 服务端：在配置端口上监听 TCP，按行收发 JSON-RPC 2.0，
 * 方法集与 [com.lin.hippyagent.core.agent.collaboration.DelegateExternalAgentTool] 的客户端实现一致。
 *
 * 端口、运行状态都来自真实 [ServerSocket]；[probe] 走真实 TCP 连接探测。
 */
class AcpServer(
    private val agentsProvider: () -> List<AcpAgentInfo>,
    private val chatHandler: suspend (agentId: String, message: String) -> Result<String>,
    private val bindAddress: String = LAN_BIND_ADDRESS
) {

    private val lock = Any()
    private var serverSocket: ServerSocket? = null
    private var scope: CoroutineScope? = null

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** 实际绑定的端口；未运行时为 0。传入 0 时由系统分配。 */
    @Volatile
    var boundPort: Int = 0
        private set

    val isRunning: Boolean
        get() = synchronized(lock) { serverSocket?.isClosed == false }

    fun start(port: Int): Result<Int> = synchronized(lock) {
        val existing = serverSocket
        if (existing != null && !existing.isClosed) {
            return@synchronized Result.success(existing.localPort)
        }
        runCatching {
            val socket = ServerSocket()
            socket.reuseAddress = true
            socket.bind(InetSocketAddress(bindAddress, port))
            val newScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
            serverSocket = socket
            boundPort = socket.localPort
            scope = newScope
            newScope.launch { acceptLoop(socket) }
            Timber.i("ACP server started on $bindAddress:$boundPort")
            boundPort
        }.onFailure { e ->
            Timber.e(e, "ACP server failed to start on $bindAddress:$port")
            closeLocked()
        }
    }

    fun stop() = synchronized(lock) { closeLocked() }

    /** 真实 TCP 连接探测：能连上本机监听端口才算运行中。 */
    fun probe(timeoutMs: Int = PROBE_TIMEOUT_MS): Boolean {
        val port = boundPort
        if (port <= 0 || !isRunning) return false
        return runCatching {
            Socket().use { it.connect(InetSocketAddress(LOOPBACK_ADDRESS, port), timeoutMs) }
            true
        }.getOrDefault(false)
    }

    private fun closeLocked() {
        runCatching { serverSocket?.close() }
        scope?.cancel()
        serverSocket = null
        scope = null
        boundPort = 0
    }

    private suspend fun CoroutineScope.acceptLoop(socket: ServerSocket) {
        while (isActive && !socket.isClosed) {
            val client = try {
                socket.accept()
            } catch (e: Exception) {
                if (isActive) Timber.w(e, "ACP server accept failed")
                return
            }
            launch { handleClient(client) }
        }
    }

    private suspend fun handleClient(client: Socket) {
        client.use { socket ->
            socket.soTimeout = READ_TIMEOUT_MS
            val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
            val writer = OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8)
            val line = reader.readLine() ?: return
            Timber.d("ACP request received")
            writer.write(handleRequest(line).toString() + "\n")
            writer.flush()
        }
    }

    private suspend fun handleRequest(raw: String): JsonObject {
        val request = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrElse {
            return errorResponse(null, -32700, "Parse error")
        }
        val id = request["id"]
        val method = request["method"]?.jsonPrimitive?.contentOrNull
        val params = request["params"] as? JsonObject ?: buildJsonObject {}

        return when (method) {
            "agent/list" -> resultResponse(id, buildJsonObject {
                put("agents", buildJsonArray {
                    agentsProvider().forEach { agent ->
                        add(buildJsonObject {
                            put("agentId", agent.agentId)
                            put("name", agent.name)
                            put("enabled", agent.enabled)
                        })
                    }
                })
            })

            "agent/status" -> resultResponse(id, buildJsonObject {
                put("running", isRunning)
                put("port", boundPort)
                put("agents", agentsProvider().count { it.enabled })
            })

            "agent/chat" -> handleChat(id, params)

            else -> errorResponse(id, -32601, "Method not found: $method")
        }
    }

    private suspend fun handleChat(id: JsonElement?, params: JsonObject): JsonObject {
        val agentId = params["agent_id"]?.jsonPrimitive?.contentOrNull
        val message = params["message"]?.jsonPrimitive?.contentOrNull
        if (agentId.isNullOrBlank() || message.isNullOrBlank()) {
            return errorResponse(id, -32602, "Missing agent_id or message")
        }
        val agent = agentsProvider().find { it.agentId == agentId }
            ?: return errorResponse(id, -32602, "Agent not found: $agentId")
        if (!agent.enabled) {
            return errorResponse(id, -32002, "Agent disabled: $agentId")
        }
        return chatHandler(agentId, message).fold(
            onSuccess = { reply ->
                resultResponse(id, buildJsonObject {
                    put("agent_id", agentId)
                    put("content", reply)
                })
            },
            onFailure = { e ->
                Timber.w(e, "ACP agent/chat failed for $agentId")
                errorResponse(id, -32000, e.message ?: "Agent execution failed")
            }
        )
    }

    private fun resultResponse(id: JsonElement?, result: JsonObject): JsonObject = buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", id ?: JsonNull)
        put("result", result)
    }

    private fun errorResponse(id: JsonElement?, code: Int, message: String): JsonObject = buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", id ?: JsonNull)
        put("error", buildJsonObject {
            put("code", code)
            put("message", message)
        })
    }

    companion object {
        /** 默认监听全部网卡，局域网内其他设备的 ACP 客户端才能连入；开关本身即为授权边界。 */
        const val LAN_BIND_ADDRESS = "0.0.0.0"
        const val LOOPBACK_ADDRESS = "127.0.0.1"
        private const val PROBE_TIMEOUT_MS = 500
        private const val READ_TIMEOUT_MS = 120_000
    }
}
