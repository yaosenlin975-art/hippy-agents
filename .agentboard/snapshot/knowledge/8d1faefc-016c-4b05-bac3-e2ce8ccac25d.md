---
id: 8d1faefc-016c-4b05-bac3-e2ce8ccac25d
slug: mcp-server-transport-security
title: MCP Server 传输层安全口径
scope: workspace
revision: 1
status: active
updated_at: 2026-11-12T06:13:42.463Z
---

# MCP Server 传输层安全口径

## 结论

- `MCPServerTransport` 默认只绑 `127.0.0.1`（`LOOPBACK_HOST`）；局域网访问必须在构造处显式传 hostname（通常 `0.0.0.0`），调用方负责风险提示。
- 鉴权：启动时由 `MCPServer.start()` 生成 32 字节 `SecureRandom` hex token（64 字符），要求 `Authorization: Bearer <token>`；比较用 `MessageDigest.isEqual`。`stop()` 清空 token。
- 请求约束：仅 `POST /mcp`；`Content-Type` 必须 `application/json`；`Content-Length` 超过 1 MiB 直接 413；非法 JSON 400；未带/带错 token 401；非 POST 405；其它路径 404。
- 现状：`MCPServer` 目前没有在 App 内接线（无启动入口、无服务端开关 UI），本卡只加固传输层；接线时应把 `authToken` 展示给用户作为配对凭据。

## 验证

`.\gradlew.bat testDebugUnitTest --tests "*MCPServer*"` → 10 例通过（401/405/404/413/415/200 + token 生成与清理）。

