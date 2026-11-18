---
id: 6d7f0504-dc77-4c56-80b3-07135e66d500
slug: dream-settings-wiring
title: "Dream 六项配置落盘与调度生效接线（DataStore 映射 + WorkManager UPDATE 策略）"
revision: 1
scope: workspace
workspace_id: 3ec7cd0d-97e4-4693-982e-e7d5575c4c58
status: active
domain: infra
category: solved
landed: landed
sources:
  - source_id: "file:app/src/main/kotlin/com/lin/hippyagent/core/memory/DreamSettings.kt"
    source_type: file
    locator: app/src/main/kotlin/com/lin/hippyagent/core/memory/DreamSettings.kt
    captured_at: 1795020439304
    content_hash: 8c2870c50aa94db919effd2727ae9166e62faf47bf5bd54c520718f809af8c79
  - source_id: "file:app/src/main/kotlin/com/lin/hippyagent/core/memory/DreamScheduler.kt"
    source_type: file
    locator: app/src/main/kotlin/com/lin/hippyagent/core/memory/DreamScheduler.kt
    captured_at: 1795020439304
    content_hash: 9b3a733da0671cf573bd8effccb0d2b99caa8b853081a5a33b028b4cf09ebef1
  - source_id: "file:app/src/main/kotlin/com/lin/hippyagent/ui/settings/DreamScreen.kt"
    source_type: file
    locator: app/src/main/kotlin/com/lin/hippyagent/ui/settings/DreamScreen.kt
    captured_at: 1795020439304
    content_hash: 6b5f5214722873b515f76ca6d7a9e272759187906930964e8b6c3bc3edd8661f
  - source_id: "file:app/src/test/kotlin/com/lin/hippyagent/core/memory/DreamSettingsMappingTest.kt"
    source_type: file
    locator: app/src/test/kotlin/com/lin/hippyagent/core/memory/DreamSettingsMappingTest.kt
    captured_at: 1795020439304
    content_hash: b5c75ac1b3ecd1c11f2fae0e1b349fadd3dfdcdef7042adf28e2af8d0cede629
evidence:
  - source_id: "file:app/src/main/kotlin/com/lin/hippyagent/core/memory/DreamSettings.kt"
    locator: "app/src/main/kotlin/com/lin/hippyagent/core/memory/DreamSettings.kt:14-102"
  - source_id: "file:app/src/main/kotlin/com/lin/hippyagent/core/memory/DreamScheduler.kt"
    locator: "app/src/main/kotlin/com/lin/hippyagent/core/memory/DreamScheduler.kt:80-158"
  - source_id: "file:app/src/main/kotlin/com/lin/hippyagent/ui/settings/DreamScreen.kt"
    locator: "app/src/main/kotlin/com/lin/hippyagent/ui/settings/DreamScreen.kt:96-196"
  - source_id: "file:app/src/test/kotlin/com/lin/hippyagent/core/memory/DreamSettingsMappingTest.kt"
    locator: "app/src/test/kotlin/com/lin/hippyagent/core/memory/DreamSettingsMappingTest.kt:11-54"
  - source_id: "file:app/src/test/kotlin/com/lin/hippyagent/core/memory/DreamSettingsMappingTest.kt"
    locator: "cmd:./gradlew testDebugUnitTest --tests 'com.lin.hippyagent.core.memory.Dream*' -> DreamSettingsMappingTest tests=4 failures=0 errors=0；compileDebugKotlin exit 0"
content_hash: 52a699ef02ada9f1cafa09d25e5c2f200fe07ec9440ef4b1be1a83fe6143caea
expires_at: null
created_at: 1795020439888
updated_at: 1795020439888
created_by: swing-w3
updated_by: swing-w3
change_note: ""
---

> 迁移说明：本页为卡 0834e7d1 的聚焦结论，承接旧快照页 d633a044（settings-switch-pages-config-wiring r2 第 4 节）口径，按当前代码复核后重建到当前工作区库。

## 结论

- 六项配置（enabled/intervalHours/onCharge/onWifi/onIdle/retentionDays）落 DataStore `dream_settings`（DreamSettingsStore，getInstance 单例，对齐 ToolSecuritySettingsStore 模式）；默认值对齐旧硬编码（true/24h/true/true/true/30 天），保证不配置时行为不变。
- 消费接线口径（与卡面「trigger 前置判断读取」的落地差异）：间隔/约束是 WorkManager 关注点，接线在 `DreamScheduler.schedule(context, config=null)`（改 suspend）——读落盘经纯函数 `DreamSettings.toDreamConfig()` 得三阶段配置；启用开关只门控周期调度，「立即触发」按钮不尊重开关（手动意图优先）；`DreamMemoryManager` 三个 trigger 只消费 retentionDays（`cleanupOldDailyMemories(dreamSettings().retentionDays)`，读取失败回退默认）。
- 间隔语义：dreamIntervalHours 只套 Deep 主阶段；Light 6h 去重 / REM 168h（+01:00-05:00 窗口）保持既定节奏，避免一个输入牵动三条周期。
- 周期生效关键：PeriodicWorkRequest 改间隔/约束后必须 `ExistingPeriodicWorkPolicy.UPDATE` 重排才生效（KEEP 保留旧 spec，改配置不生效；UPDATE 不重置周期起点）。dreamEnabled=false → cancelUniqueWork 三阶段。
- UI 写入模式：VM 持 StateFlow，每次修改 400ms 去抖后 store.update + `DreamScheduler.schedule(application)` 重放；间隔/保留天数为数字文本框，update 参数可空——非法输入传 null 保留旧落盘值，数字 coerceIn 到 1-8760 / 1-365。

## 复用要点

- 「设置页开关改了不生效」类修复模板：UI→Store（DataStore）→纯函数映射→调度器/管理器读取；映射函数独立于 Android 类（JVM 可测），Android 依赖（Context/DataStore/WorkManager）留在不可单测的薄壳里。
- WorkManager 周期任务参数可变时一律 UPDATE；KEEP 只适合启动恢复且参数永不变的场景。

## 验证

- `./gradlew compileDebugKotlin` exit 0。
- `./gradlew testDebugUnitTest --tests 'com.lin.hippyagent.core.memory.Dream*'`：DreamSettingsMappingTest 4/4 failures=0（默认值保真三阶段 6/24/168+三约束 true+30 天、改间隔只映射 Deep、禁用取消三阶段、约束开关映射 execution）。
- DataStore 读写与 WorkManager 重排端到端：未验证（需真机/模拟器 Android 环境；JVM 单测只覆盖纯映射函数）。
