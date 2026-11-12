---
id: 009ef782-cab0-4eac-bfbd-efcc1d65f13c
slug: mission-success-verification
title: Mission 成功判定与验证命令执行口径
scope: workspace
revision: 1
status: active
updated_at: 2026-11-12T07:20:42.588Z
---

# Mission 成功判定与验证命令口径

## 结论

User Story 是否完成，必须同时满足：**本轮**确实产生了新的 assistant 产出，且验证命令退出码为 0。
不能用「会话里最后一条 assistant 消息非空」判定——上一轮的回复会一直留在会话里，导致
本轮什么都没做也被判成功。

## 判定实现

- 执行前记录 `sessionStore.getMessages(sessionId).size`；
- 执行后取 `messages.drop(before)` 中最后一条 ASSISTANT 消息，内容非空白才算 `hasNewOutput`；
- 若配置了 `verifyCommand` 且 `hasNewOutput`，执行验证；成功条件为
  `isStorySuccessful(hasNewOutput, verification)`（无验证命令时只要求有新产出）。

## 验证命令执行环境

- 以退出码为准：0 通过；非 0 记 `验证失败(exit=N): <stdout+stderr 前 500 字>`；
- 60s 超时，超时 `destroyForcibly` 强杀并判失败（复用 `runProcessWithTimeout`，stdout/stderr 并发消费）；
- 当前在宿主 shell 执行，不进 PRoot 容器。原因：`MissionConfig.workspaceDir` 是宿主路径
  （`<filesDir>/workspaces/<agentId>`），Mission 流程没有容器 init/路径映射步骤；
  容器化需要单独接入 `PRootEngine` 并明确 guest/host 路径边界。
- `runVerificationCommand(command, workspaceDir, timeoutMs, shell)` 抽成 internal 顶层函数，
  `shell` 可注入，便于在 Windows JVM 单测里用 `cmd /c` 跑通退出码与超时用例。

## 目录口径

- PRD 落盘：`MissionRunner(missionsDir = filesDir/missions)` + `taskId`，不再用 `user.dir`；
- Agent 工作区：`filesDir/workspaces/<agentId>`，与 `WorkspaceManager` 一致（旧代码写成
  `workspace/` 单数，已修正）。

## 验证套路

纯 JVM 单测覆盖 8 例：`isStorySuccessful` 四种组合；`cmd /c exit 0` 通过、
`cmd /c exit 3` 失败且详情带 exit=3、`Start-Sleep 60` 在 2s 超时判失败并快速返回、
工作目录不存在时返回异常详情而非误判成功。

