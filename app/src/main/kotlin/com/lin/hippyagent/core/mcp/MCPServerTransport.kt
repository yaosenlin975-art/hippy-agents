package com.lin.hippyagent.core.mcp

import fi.iki.elonen.NanoHTTPD
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import timber.log.Timber
import java.security.MessageDigest

/**
 * MCP HTTP 传输层。
 *
 * 安全门槛：
 * - 默认只绑回环地址 [LOOPBACK_HOST]，局域网访问必须由调用方显式传入 hostname。
 * - 所有请求必须带 `Authorization: Bearer <token>`。
 * - 只接受 `application/json`，且 body 不超过 [maxBodyBytes]。
 */
class MCPServerTransport(
    port: Int,
    private val requestHandler: (JsonObject) -> JsonObject,
    private val authToken: String,
    hostname: String = LOOPBACK_HOST,
    private val maxBodyBytes: Long = DEFAULT_MAX_BODY_BYTES
) : NanoHTTPD(hostname, port) {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    override fun serve(session: IHTTPSession): Response {
        if (session.method != Method.POST) {
            return jsonError(Response.Status.METHOD_NOT_ALLOWED, -32600, "Only POST allowed")
        }

        if (session.uri != "/mcp") {
            return jsonError(Response.Status.NOT_FOUND, -32600, "Not found, use POST /mcp")
        }

        if (!hasValidToken(session.headers["authorization"])) {
            Timber.w("MCP Server: rejected unauthenticated request from ${session.remoteIpAddress}")
            return jsonError(Response.Status.UNAUTHORIZED, -32001, "Unauthorized")
        }

        val contentType = session.headers["content-type"] ?: ""
        if (!contentType.startsWith("application/json")) {
            return jsonError(
                Response.Status.UNSUPPORTED_MEDIA_TYPE,
                -32600,
                "Content-Type must be application/json"
            )
        }

        val contentLength = session.headers["content-length"]?.toLongOrNull() ?: 0L
        if (contentLength > maxBodyBytes) {
            return jsonError(Response.Status.PAYLOAD_TOO_LARGE, -32600, "Request body too large")
        }

        val body = runCatching { readBody(session) }
            .getOrElse { e ->
                Timber.e(e, "MCP Server: failed to read request body")
                return jsonError(Response.Status.BAD_REQUEST, -32700, "Parse error: ${e.message}")
            }

        val requestElement = runCatching { json.parseToJsonElement(body) }
            .getOrElse { e ->
                Timber.e(e, "MCP Server: invalid JSON")
                return jsonError(Response.Status.BAD_REQUEST, -32700, "Parse error: ${e.message}")
            }

        val request = requestElement.jsonObject
        val response = requestHandler(request)
        val responseStr = response.toString()

        return newFixedLengthResponse(
            Response.Status.OK,
            "application/json",
            responseStr
        )
    }

    /** 常量时间比较，避免按字节提前返回泄露 token 前缀 */
    private fun hasValidToken(header: String?): Boolean {
        val prefix = "Bearer "
        if (header == null || !header.startsWith(prefix)) return false
        return MessageDigest.isEqual(
            header.removePrefix(prefix).toByteArray(Charsets.UTF_8),
            authToken.toByteArray(Charsets.UTF_8)
        )
    }

    private fun jsonError(status: Response.IStatus, code: Int, message: String): Response =
        newFixedLengthResponse(
            status,
            "application/json",
            """{"jsonrpc":"2.0","id":null,"error":{"code":$code,"message":"$message"}}"""
        )

    private fun readBody(session: IHTTPSession): String {
        val contentLength = session.headers["content-length"]?.toLongOrNull() ?: 0L
        if (contentLength == 0L) return ""

        val files = mutableMapOf<String, String>()
        session.parseBody(files)
        return files["postData"] ?: ""
    }

    fun startServer(): Result<Unit> = runCatching {
        start()
        Timber.i("MCP Server transport started on $hostname:$listeningPort")
    }

    fun stopServer() {
        stop()
        Timber.i("MCP Server transport stopped")
    }

    companion object {
        /** 默认只监听回环地址 */
        const val LOOPBACK_HOST = "127.0.0.1"

        /** 请求体上限 1 MiB */
        const val DEFAULT_MAX_BODY_BYTES = 1024L * 1024L
    }
}
