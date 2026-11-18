---
id: ea661377-0d3a-430e-b659-962d74c4b0f1
slug: system-hooks-receiver-flags-and-dispatch-gate
title: "系统广播接收器 NOT_EXPORTED 无损收敛与事件分发双闸门"
revision: 1
scope: workspace
workspace_id: 3ec7cd0d-97e4-4693-982e-e7d5575c4c58
status: active
domain: infra
category: solved
landed: landed
sources:
  - source_id: "file:app/src/main/kotlin/com/lin/hippyagent/core/hooks/system/SystemHooks.kt"
    source_type: file
    locator: app/src/main/kotlin/com/lin/hippyagent/core/hooks/system/SystemHooks.kt
    captured_at: 1795018483560
    content_hash: 06493636cd9d2a26b34ed30dbc9b35478d1422c6a09080ba09e9e6e386bdcfdd
  - source_id: "file:app/src/main/kotlin/com/lin/hippyagent/core/hooks/system/SystemEventDispatcher.kt"
    source_type: file
    locator: app/src/main/kotlin/com/lin/hippyagent/core/hooks/system/SystemEventDispatcher.kt
    captured_at: 1795018483560
    content_hash: dc535a7266297bf4a1c8a05dd89dd977152bd1cfe9e48669ccb1a549c11884bf
evidence:
  - source_id: "file:app/src/main/kotlin/com/lin/hippyagent/core/hooks/system/SystemHooks.kt"
    locator: "app/src/main/kotlin/com/lin/hippyagent/core/hooks/system/SystemHooks.kt:24-45"
  - source_id: "file:app/src/main/kotlin/com/lin/hippyagent/core/hooks/system/SystemEventDispatcher.kt"
    locator: "app/src/main/kotlin/com/lin/hippyagent/core/hooks/system/SystemEventDispatcher.kt:23-59"
  - source_id: "file:app/src/main/kotlin/com/lin/hippyagent/core/hooks/system/SystemHooks.kt"
    locator: "cmd:gradlew :app:testDebugUnitTest --tests com.lin.hippyagent.core.hooks.* -> 8/8 failures=0"
content_hash: 02be1117b1534f4e26566f1e20d1e89d449ba82f3a98a83403b3397cc12b7f34
expires_at: null
created_at: 1795018484218
updated_at: 1795018484218
created_by: swing-w3
updated_by: swing-w3
change_note: ""
---

## 结论

- 若 BroadcastReceiver 的 IntentFilter 内全部 action 都是系统保护广播（AOSP framework 声明，仅系统可发送：SMS_RECEIVED、PHONE_STATE、PACKAGE_*、BATTERY_LOW、POWER_CONNECTED/DISCONNECTED、SCREEN_ON/OFF 等），把注册 flags 改为 RECEIVER_NOT_EXPORTED 无功能损失：系统直发的保护广播不走接收方导出校验，仍正常送达；第三方 App 同名伪造广播被挡。本仓 6 个系统 hook（sms/call/notification/battery/screen/app_install）逐 action 核对全为保护广播，统一收敛进常量表 SYSTEM_RECEIVER_FLAGS（SystemHooks.kt:24-31），调用点 getValue(name) 取值，杜绝新 hook 漏带 flag 或误用 EXPORTED。
- 系统事件驱动 Agent 回合用双闸门限流：① 类型级时间窗去重（SystemEventType.minIntervalMs，SystemHookManager 去重缓存）挡同类广播风暴；② 全局在飞上限（SystemEventGate，Semaphore(maxConcurrent=1)，tryEnter/exit 包住整回合，超限丢弃 + Timber.w）挡跨类型并发回合互抢。闸门参数走构造注入，单测可用 coroutines-test 直接验证（10 连投只放行 1）。
- 广播 action→事件语义映射抽纯函数（powerActionToSystemEvent）：未知 action 返回 null 不触发回调；ACTION_POWER_DISCONNECTED 必须映射为独立 BATTERY_DISCHARGING（「设备已断开电源」），不得复用充电事件。

## 验证

`./gradlew :app:testDebugUnitTest --tests 'com.lin.hippyagent.core.hooks.*'`：SystemHooksReceiverFlagsTest 2/2（常量表全 NOT_EXPORTED + 源码零 RECEIVER_EXPORTED 残留）、PowerEventMappingTest 3/3、SystemEventDispatcherGateTest 3/3，合计 tests=8 failures=0。真机广播送达行为未实测（卡面验收以单测为准）。
