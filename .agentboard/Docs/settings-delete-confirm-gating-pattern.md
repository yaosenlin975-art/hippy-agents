---
id: f7ce6d75-d3d9-439f-b756-ffc45af9a0f2
slug: settings-delete-confirm-gating-pattern
title: "设置页删除入口统一二次确认门控"
revision: 1
scope: workspace
workspace_id: 3ec7cd0d-97e4-4693-982e-e7d5575c4c58
status: active
domain: ui
category: solved
landed: null
sources:
  - source_id: "file:app/src/main/kotlin/com/lin/hippyagent/ui/settings/mcp/MCPScreen.kt"
    source_type: file
    locator: app/src/main/kotlin/com/lin/hippyagent/ui/settings/mcp/MCPScreen.kt
    captured_at: 1763478000000
    content_hash: f6df58a950e994d727f0621d0fad5f59fd42a0cf2084556b786e6111f52dec79
  - source_id: "file:app/src/main/kotlin/com/lin/hippyagent/ui/settings/ProviderDetailScreen.kt"
    source_type: file
    locator: app/src/main/kotlin/com/lin/hippyagent/ui/settings/ProviderDetailScreen.kt
    captured_at: 1763478000000
    content_hash: b66b95175ef9657d36153e38483bab35e1aeadb3274678116690d4bc7c779d52
  - source_id: "file:app/src/main/kotlin/com/lin/hippyagent/ui/settings/env/EnvVarsScreen.kt"
    source_type: file
    locator: app/src/main/kotlin/com/lin/hippyagent/ui/settings/env/EnvVarsScreen.kt
    captured_at: 1763478000000
    content_hash: cbbcec534bfb456b69add686245b111514d5a78c965fa66ff678c8454c45b39a
  - source_id: "file:app/src/main/kotlin/com/lin/hippyagent/ui/settings/acp/AcpClientScreen.kt"
    source_type: file
    locator: app/src/main/kotlin/com/lin/hippyagent/ui/settings/acp/AcpClientScreen.kt
    captured_at: 1763478000000
    content_hash: 025345a7b5254d47e05b2837d8fcc020366351ad277509578f818f7266cea115
evidence:
  - source_id: "file:app/src/main/kotlin/com/lin/hippyagent/ui/settings/mcp/MCPScreen.kt"
    locator: "app/src/main/kotlin/com/lin/hippyagent/ui/settings/mcp/MCPScreen.kt:122-189"
  - source_id: "file:app/src/main/kotlin/com/lin/hippyagent/ui/settings/ProviderDetailScreen.kt"
    locator: "app/src/main/kotlin/com/lin/hippyagent/ui/settings/ProviderDetailScreen.kt:155-234"
  - source_id: "file:app/src/main/kotlin/com/lin/hippyagent/ui/settings/env/EnvVarsScreen.kt"
    locator: "app/src/main/kotlin/com/lin/hippyagent/ui/settings/env/EnvVarsScreen.kt:304-329"
  - source_id: "file:app/src/main/kotlin/com/lin/hippyagent/ui/settings/acp/AcpClientScreen.kt"
    locator: "app/src/main/kotlin/com/lin/hippyagent/ui/settings/acp/AcpClientScreen.kt:144-171"
  - source_id: "file:app/src/main/kotlin/com/lin/hippyagent/ui/settings/mcp/MCPScreen.kt"
    locator: "cmd:./gradlew compileDebugKotlin"
content_hash: 8f79f62939a67ce03c1dc25c0bf1c01e4e8cd30c45243b60e0a2f7a1bd20052d
expires_at: null
created_at: 1795020998378
updated_at: 1795020998378
created_by: swing-w3
updated_by: swing-w3
change_note: ""
---

# 设置页删除入口统一二次确认门控

## 约定

设置页所有删除入口（MCP 客户端 / 模型 / 环境变量 / ACP 远端服务器）必须先弹 AlertDialog 确认，禁止 onDelete 直调 ViewModel 删除方法。新增删除入口沿用同一形态。

## 实现模式（pending 状态门控）

- `var pendingDeleteXxx by remember { mutableStateOf<Xxx?>(null) }`，onDelete 只赋值 pending，不触发删除。
- `pendingDeleteXxx?.let { ... AlertDialog(...) }` 渲染对话框；onDismissRequest 与 dismissButton 只清 pending（取消不落库）；confirmButton 先清 pending 再调 VM 删除（`viewModel.deleteXxx(...)`）。
- 确认按钮红字 `MaterialTheme.colorScheme.error`，按钮文案复用全局 `R.string.delete` / `R.string.cancel`；标题带操作对象名（`%1$s`），正文写不可恢复后果。每处删除新增 title+message 一对 strings.xml 条目，不共用泛化文案。

## 复核命令

`grep -n 'viewModel\.delete\|viewModel\.removeServer\|deleteModel\|deleteClient' <四个 Screen>` —— 每个文件 VM 删除调用只允许出现一次且位于 AlertDialog confirmButton 块内；出现于列表项 onClick 即为回归。

## 限制

- 对话框弹出/取消交互属 Compose UI 行为，JVM 单测覆盖不了，验证 = 编译 + 上述静态复核；真机交互未验证。
