---
id: 51bc5af8-d0f9-4251-a4e0-2fe2afdeb1e6
slug: acp-local-server
title: "本机 ACP 服务端：协议契约、真实状态源与智能体执行接线"
revision: 1
scope: workspace
workspace_id: 3ec7cd0d-97e4-4693-982e-e7d5575c4c58
status: active
domain: infra
category: solved
landed: landed
sources:
  - source_id: "file:app/src/main/kotlin/com/lin/hippyagent/core/acp/AcpServer.kt"
    source_type: file
    locator: app/src/main/kotlin/com/lin/hippyagent/core/acp/AcpServer.kt
    captured_at: 1795020164255
    content_hash: c4fc632dbf6230abc960d8171318bc23dd34c6531e7938ba4bd14cb54cf91fe6
  - source_id: "file:app/src/main/kotlin/com/lin/hippyagent/ui/settings/acp/ACPViewModel.kt"
    source_type: file
    locator: app/src/main/kotlin/com/lin/hippyagent/ui/settings/acp/ACPViewModel.kt
    captured_at: 1795020164255
    content_hash: fdc377bef4714d47d8469039b39bf1475d7736be627a85f8d10f3920c3514e3c
  - source_id: "file:app/src/test/kotlin/com/lin/hippyagent/core/acp/AcpServerTest.kt"
    source_type: file
    locator: app/src/test/kotlin/com/lin/hippyagent/core/acp/AcpServerTest.kt
    captured_at: 1795020164255
    content_hash: a9b57feec5e5ff3be2de7028e3c26dd41f821d2b5c16b6588257399a361cdfde
evidence:
  - source_id: "file:app/src/main/kotlin/com/lin/hippyagent/core/acp/AcpServer.kt"
    locator: "app/src/main/kotlin/com/lin/hippyagent/core/acp/AcpServer.kt:40-100,126-204"
  - source_id: "file:app/src/main/kotlin/com/lin/hippyagent/ui/settings/acp/ACPViewModel.kt"
    locator: "app/src/main/kotlin/com/lin/hippyagent/ui/settings/acp/ACPViewModel.kt:24-106"
  - source_id: "file:app/src/test/kotlin/com/lin/hippyagent/core/acp/AcpServerTest.kt"
    locator: "app/src/test/kotlin/com/lin/hippyagent/core/acp/AcpServerTest.kt:40-122"
  - source_id: "file:app/src/test/kotlin/com/lin/hippyagent/core/acp/AcpServerTest.kt"
    locator: "cmd:./gradlew testDebugUnitTest --tests 'com.lin.hippyagent.core.acp.*' -> AcpServerTest tests=4 failures=0 errors=0；compileDebugKotlin exit 0"
content_hash: 13bddc31ae097e0d179607d09ee812ed5ceb9c4a1a245dbc465d823dc4b5d498
expires_at: null
created_at: 1795020165111
updated_at: 1795020165111
created_by: swing-w3
updated_by: swing-w3
change_note: ""
---

> 迁移说明：本页承接工作区库下沉前旧快照页 d5bd6956（r1/r2，.agentboard/snapshot/knowledge/）的结论，按当前代码复核后重建。

## 结论

- 服务端为真实 TCP ServerSocket + 按行 JSON-RPC 2.0（AcpServer.kt），方法集与客户端 DelegateExternalAgentTool 对齐：agent/list（读真实智能体配置）、agent/status（返回 running/port/enabled 数）、agent/chat（走 AgentFactory.processMessage，与聊天页同链路，回帖取落库的最后一条 ASSISTANT 非空消息）。
- 运行状态的唯一可信源是真实端口：`isRunning` 看 ServerSocket 未关闭，`probe()` 走真实回环 TCP 连接；UI（ACPViewModel.refreshStatus）= `isRunning && probe()`，不再使用 remember 本地布尔。页面可见期每 2s 轮询刷新。
- 配置落盘：启用状态与端口存 SharedPreferences（acp_server_config，默认 8090，合法域 1024-65535）；改端口时若服务运行中立即 stop+start 使新端口生效；显示端口运行中取 boundPort（系统分配时可能是 0 端口实际值），未运行取配置值。
- 绑定口径（安全红线）：仅监听 127.0.0.1 回环。协议无鉴权且 agent/chat 走真实执行链路，回环即满足本机客户端功能；曾绑 0.0.0.0 供局域网连入，因无鉴权属「功能即后门」已回改（默认构造参数 LOOPBACK_ADDRESS，无 LAN 常量）。局域网暴露属新需求，需先做鉴权设计。usage guide 文案（values/values-en acp_usage_guide_steps）同步为本机回环语义。
- start 幂等：已监听时返回现有端口；传端口 0 由系统分配（boundPort 取实际值）；stop 关闭 socket 并取消协程域、boundPort 归零。

## 验证

- `./gradlew compileDebugKotlin` exit 0。
- `./gradlew testDebugUnitTest --tests 'com.lin.hippyagent.core.acp.*'`：AcpServerTest 4/4 failures=0（绑定后真实 TCP 请求 list/status/chat 应答、-32601/-32602/-32002/-32700 错误码、chat 失败 -32000 透传、start 幂等与 boundPort 生命周期）。
- 真机 UI 交互（开关启停、端口弹窗、2s 刷新）：未验证（需模拟器/真机，本轮无设备）。
