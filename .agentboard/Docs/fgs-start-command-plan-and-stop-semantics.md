---
id: 12588fdc-35d1-41e6-869f-7a0f0c233a0a
slug: fgs-start-command-plan-and-stop-semantics
title: "前台服务启动决策纯函数化与 O+ 停止/粘性重启语义"
revision: 1
scope: workspace
workspace_id: 3ec7cd0d-97e4-4693-982e-e7d5575c4c58
status: active
domain: infra
category: solved
landed: landed
sources:
  - source_id: "file:app/src/main/kotlin/com/lin/hippyagent/core/service/AgentForegroundService.kt"
    source_type: file
    locator: app/src/main/kotlin/com/lin/hippyagent/core/service/AgentForegroundService.kt
    captured_at: 1795018934958
    content_hash: c078161ac25733cba95754bbe3c616a551c80b8d8826c31f056f232b0a30863b
  - source_id: "file:app/src/test/kotlin/com/lin/hippyagent/core/service/AgentForegroundServiceTest.kt"
    source_type: file
    locator: app/src/test/kotlin/com/lin/hippyagent/core/service/AgentForegroundServiceTest.kt
    captured_at: 1795018934958
    content_hash: 49eb64ac8608db9610ccc5c628d88b57622c4fb9745f554d117743be483d3b5e
evidence:
  - source_id: "file:app/src/main/kotlin/com/lin/hippyagent/core/service/AgentForegroundService.kt"
    locator: "app/src/main/kotlin/com/lin/hippyagent/core/service/AgentForegroundService.kt:39-60,80-84,112-140"
  - source_id: "file:app/src/test/kotlin/com/lin/hippyagent/core/service/AgentForegroundServiceTest.kt"
    locator: "app/src/test/kotlin/com/lin/hippyagent/core/service/AgentForegroundServiceTest.kt:24-96"
  - source_id: "file:app/src/main/kotlin/com/lin/hippyagent/core/service/AgentForegroundService.kt"
    locator: "cmd:gradlew :app:testDebugUnitTest --tests com.lin.hippyagent.core.service.* -> 8/8 failures=0"
content_hash: 2777967a82a5d809e186e99326d3d7643343b6625feea49dfa9179ff6df0b69c
expires_at: null
created_at: 1795018935763
updated_at: 1795018935763
created_by: swing-w3
updated_by: swing-w3
change_note: ""
---

## 结论

- 前台服务的 onStartCommand 决策抽成纯函数 `resolveStartCommand(action, hasAgentId): StartCommandPlan(ensureForeground, returnSticky)`（伴生对象、不触 Android API），onStartCommand 只消费 plan：入口按 ensureForeground 统一补 startForeground，返回值由 returnSticky 映射 START_STICKY/START_NOT_STICKY。收益：Service/Notification 在 JVM 单测是 android.jar 桩跑不起来，纯函数抽取后决策分支可全部 JVM 直测，无需 Robolectric。
- 语义要点（坑）：① START_STICKY 粘性重启 intent 为 null，若 when(intent?.action) 无匹配分支且不补 startForeground，系统 5s 收不到前台通知即抛 ForegroundServiceDidNotStartInTimeException/杀进程——null 分支必须 ensureForeground=true 且仍返回 START_STICKY，agentId 用 runningAgentId ?: "default" 兜底；② 停止路径不得用 startService（O+ 后台抛 IllegalStateException），也不得经 startForegroundService 发 ACTION_STOP（同样触发 5s 前台时限判定）——直接 stopService/stopSelf；③ ACTION_START 缺 agentId 无法运行：不补前台 + START_NOT_STICKY；④ 经 startForegroundService 进来的 action（如 REFRESH）必须补前台。
- 防回退：源码级断言（读 kt 文件文本）断言 stop() 体内无裸 startService、onStartCommand 必须经 plan 守卫且 startForeground 在守卫内；与纯函数断言互补。源码断言定位用「substringAfter(函数签名) 到下一函数」截取函数体，模块工作目录下相对路径 src/main/... 即可命中。

## 验证

`./gradlew :app:testDebugUnitTest --tests 'com.lin.hippyagent.core.service.*'`：AgentForegroundServiceTest tests=8 failures=0（纯函数 6 + 源码防回退 2）。真机粘性重启与后台停止路径未实测（需 adb 制造，验收以单测为准）。
