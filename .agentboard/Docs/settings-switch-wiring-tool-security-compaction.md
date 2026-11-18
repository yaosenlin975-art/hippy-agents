---
id: 3c80b0cc-8500-4dc3-b88b-3c30e234768f
slug: settings-switch-wiring-tool-security-compaction
title: "设置页装饰开关接线为真实配置：全局 DataStore 与 per-agent RunningConfig 双轨"
revision: 1
scope: workspace
workspace_id: 3ec7cd0d-97e4-4693-982e-e7d5575c4c58
status: active
domain: ui
category: solved
landed: null
sources:
  - source_id: "file:app/src/main/kotlin/com/lin/hippyagent/core/security/ToolSecuritySettings.kt"
    source_type: file
    locator: app/src/main/kotlin/com/lin/hippyagent/core/security/ToolSecuritySettings.kt
    captured_at: 1763478000000
    content_hash: b3112bf7a06d52e810c780df492135f728ad73d19c98df06e6b92094c86deb7b
  - source_id: "file:app/src/main/kotlin/com/lin/hippyagent/core/agent/AgentToolExecution.kt"
    source_type: file
    locator: app/src/main/kotlin/com/lin/hippyagent/core/agent/AgentToolExecution.kt
    captured_at: 1763478000000
    content_hash: 70cee8c24c084803bd63ae61b08e8315f37d49eb9d84fb5d365ffe6b5fc2b243
  - source_id: "file:app/src/main/kotlin/com/lin/hippyagent/ui/settings/MemoryCompactionViewModel.kt"
    source_type: file
    locator: app/src/main/kotlin/com/lin/hippyagent/ui/settings/MemoryCompactionViewModel.kt
    captured_at: 1763478000000
    content_hash: d193e8afe39121a12964bbce2eaf9a116c5bf7600f163cd66c24c4ef7b506d55
  - source_id: "file:app/src/main/kotlin/com/lin/hippyagent/core/security/ToolApprovalManager.kt"
    source_type: file
    locator: app/src/main/kotlin/com/lin/hippyagent/core/security/ToolApprovalManager.kt
    captured_at: 1763478000000
    content_hash: 4683fdfac9b4a312b080e713e3ff869239fc7619a14fbe51aab3d9e4b28674bc
  - source_id: "file:app/src/main/kotlin/com/lin/hippyagent/core/context/ContextManager.kt"
    source_type: file
    locator: app/src/main/kotlin/com/lin/hippyagent/core/context/ContextManager.kt
    captured_at: 1763478000000
    content_hash: 728b0c2697aa5e631bc332a5aaf7737ba094d714f4f347eab0a5a24bf7f80ffd
evidence:
  - source_id: "file:app/src/main/kotlin/com/lin/hippyagent/core/agent/AgentToolExecution.kt"
    locator: "app/src/main/kotlin/com/lin/hippyagent/core/agent/AgentToolExecution.kt:353-480"
  - source_id: "file:app/src/main/kotlin/com/lin/hippyagent/core/context/ContextManager.kt"
    locator: "app/src/main/kotlin/com/lin/hippyagent/core/context/ContextManager.kt:87"
  - source_id: "file:app/src/main/kotlin/com/lin/hippyagent/core/security/ToolSecuritySettings.kt"
    locator: "cmd:./gradlew compileDebugKotlin"
  - source_id: "file:app/src/main/kotlin/com/lin/hippyagent/core/security/ToolSecuritySettings.kt"
    locator: "cmd:./gradlew testDebugUnitTest --tests com.lin.hippyagent.core.security.ToolSecuritySettingsTest --tests com.lin.hippyagent.ui.settings.MemoryCompactionMappingTest"
content_hash: a74d15dde3291ba7990ec8a4efa59b4fddca5c07fccb50522a5a1b925599f61c
expires_at: null
created_at: 1795020784991
updated_at: 1795020784991
created_by: swing-w3
updated_by: swing-w3
change_note: ""
---

# 设置页装饰开关接线为真实配置：全局 DataStore 与 per-agent RunningConfig 双轨

## 问题模式

设置页开关只有 `remember` 本地状态：退出即还原、执行侧无消费者。修复前 ToolApprovalsScreen / MemoryCompactionScreen / ToolSecurityScreen 三页全部命中；其中「禁止 shell」「全部拒绝」属安全语义，误导性强。接线判定口径：`git grep -n <开关名> -- app/src/main/kotlin` 命中里必须有持久化写入方 + 执行侧读取方，且开关名只剩一处真实来源。

## 双轨选型（按配置作用域分流）

- **全局策略/开关**（与具体 agent 无关）→ DataStore Preferences 单例 Store。新增 `core/security/ToolSecuritySettings.kt` 的 `ToolSecuritySettingsStore`（`preferencesDataStore(name = "tool_security_settings")`，`getInstance` DCL 单例，模式对齐既有 ToolGuardSettings）。ToolSecurityScreen 五项（policy/file/network/shell/sms）与 ToolApprovalsScreen 两项（requireApproval/approvalTimeoutSec）共用同一 Store：工具策略与审批开关在执行侧是同一次闸门判定，拆两个文件反而制造竞态。
- **per-agent 配置** → 复用 `AgentRepository.getRunningConfig/saveRunningConfig`（agents/<agentId>.json）+ `agentFactory.reloadAgent(agentId)`，与 RunningConfigViewModel 同口径。MemoryCompactionScreen 三项走此轨（autoCompact→contextCompactConfig.enabled、keepRecent→toolResultPruningConfig.pruningRecentN）。
- UI 侧形态：`remember` 初值仍保留（默认值），`LaunchedEffect` 里 `flow.first()` 回读覆盖；写入走 `scope.launch { store.setXxx() }`。文本输入去抖 400ms（ViewModel 内 persistJob cancel+delay）。

## 执行侧消费点

- 闸门位置：`AgentToolExecution.executeToolCall` 每次工具调用前 `ToolSecuritySettingsStore.getInstance(context).runtimeConfigFlow.first()` 取快照；顺序为 出站审批（ProvenancePipeline，forceAsk 不受开关豁免）→ 全部拒绝（policy=DENY_ALL 短路）→ 分类访问开关（`blockingCategory`，未归类工具放行）→ 既有 ToolGuardian 高风险审批（`approvalRequired(policy)` 为 false 时自动放行，`approvalTimeoutSec` 透传 requestApproval）。
- 工具名→分类：精确名表 + 前缀兜底（gradle_/execute_/run_→SHELL、sms_→SMS、web_→NETWORK），新增工具无需改闸门代码，未归类默认不受限。
- 记忆压缩执行侧：ContextManager/AgentLlmExecution 直接读 `lightContextConfig.contextCompactConfig`，与设置页写回字段同源，无第二份配置。

## 换算与钳制（字符 ↔ ratio）

页面单位为字符，执行侧单位为 token（ratio）：`chars = compactThresholdRatio * maxInputLength * tokenCountEstimateDivisor`（默认 0.8×131072×4=419430）；写回 `ratio = chars / 分母` 钳制 [0.05, 1.0]，非法输入（null/≤0）保留旧值。round-trip 断言容差 ±2 字符。

## 双重超时竞态口径

审批链路两层超时：TaskApprovalService 内部 node.timeoutSec 与外层 `withTimeoutOrNull`。外层必须 = (timeoutSec + 10)s，固定值会与可配置内层脱钩产生竞态。默认 300s 与旧硬编码一致（`DEFAULT_APPROVAL_TIMEOUT_SEC`，Store 写入侧再钳 [5, 3600]）。

## 验证方法

- JVM 用例断言读取路径，不起 Android：映射纯函数（withMemoryCompactionSettings/compactionThresholdChars round-trip）+ 闸门纯函数（fromToolName/blockingCategory/approvalRequired）+ 默认值等于旧硬编码。
- 复核命令：`git grep -n -E 'requireApproval|autoCompact|shellAccess' -- app/src/main/kotlin`，每个开关只剩 Store/ViewModel 一处真实来源、UI 与执行侧均引用该来源。
- 重启保持属真机项：DataStore 与 RunningConfig 均为磁盘持久化，JVM 侧无法覆盖，标注真机未验证。
