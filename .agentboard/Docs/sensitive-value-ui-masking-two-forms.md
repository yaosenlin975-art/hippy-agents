---
id: 3f3ba0c7-2eac-4a7e-8a65-b230161460ce
slug: sensitive-value-ui-masking-two-forms
title: "敏感值 UI 遮蔽：输入框与只读展示两形态"
revision: 1
scope: workspace
workspace_id: 3ec7cd0d-97e4-4693-982e-e7d5575c4c58
status: active
domain: ui
category: solved
landed: null
sources:
  - source_id: "file:app/src/main/kotlin/com/lin/hippyagent/ui/settings/env/EnvVarsScreen.kt"
    source_type: file
    locator: app/src/main/kotlin/com/lin/hippyagent/ui/settings/env/EnvVarsScreen.kt
    captured_at: 1763478000000
    content_hash: cbbcec534bfb456b69add686245b111514d5a78c965fa66ff678c8454c45b39a
  - source_id: "file:app/src/main/kotlin/com/lin/hippyagent/ui/settings/ApiKeyManagementScreen.kt"
    source_type: file
    locator: app/src/main/kotlin/com/lin/hippyagent/ui/settings/ApiKeyManagementScreen.kt
    captured_at: 1763478000000
    content_hash: 060dd9e972a7a7b3e1d193635dae9c822251756bf84743d16b9492ab2c3faf78
evidence:
  - source_id: "file:app/src/main/kotlin/com/lin/hippyagent/ui/settings/env/EnvVarsScreen.kt"
    locator: "app/src/main/kotlin/com/lin/hippyagent/ui/settings/env/EnvVarsScreen.kt:261-299"
  - source_id: "file:app/src/main/kotlin/com/lin/hippyagent/ui/settings/ApiKeyManagementScreen.kt"
    locator: "app/src/main/kotlin/com/lin/hippyagent/ui/settings/ApiKeyManagementScreen.kt:231-248"
  - source_id: "file:app/src/main/kotlin/com/lin/hippyagent/ui/settings/env/EnvVarsScreen.kt"
    locator: "cmd:./gradlew compileDebugKotlin"
content_hash: 5530986eb6a03a2ac8d69f5933433c8cb0208e4454a5098a0e220cb65925bb9a
expires_at: null
created_at: 1795021401613
updated_at: 1795021401613
created_by: swing-w3
updated_by: swing-w3
change_note: ""
---

# 敏感值 UI 遮蔽：输入框与只读展示两形态

## 约定

设置页展示潜在敏感值（API key、环境变量值、token）一律默认遮蔽 + 眼睛图标临时显示；不做按 key 名启发式放行（KEY/TOKEN/SECRET 命名只是提示，非敏感命名也可能存密钥），遮蔽默认覆盖全部非空值。

## 两种形态（按控件类型选）

- **可编辑 OutlinedTextField**：`visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation()` + trailingIcon 放 Visibility/VisibilityOff 切换。范例：ApiKeyManagementScreen.kt:231-248。
- **只读 Text 列表项**：无 visualTransformation 可用，改用固定长度掩码字面量（`"••••••••"`）替换真实值渲染；`var revealed by remember(item.key) { mutableStateOf(false) }` 按条目独立，confirm 后重组/滚动复用即回落遮蔽。范例：EnvVarsScreen.kt:261-299。

## 细节

- 掩码必须**固定长度**，不按真实值长度生成圆点：长度本身是信息（token 位数爆破面），截图可对比。
- 空值不参与遮蔽：`value.isBlank()` 直接显示既有「(空)」占位且不渲染眼睛图标，避免空值也带交互噪音。
- 眼睛图标 contentDescription 随状态切换（显示值/隐藏值），无障碍朗读与状态一致。
- 临时显示只改 UI 态，不落盘：revealed 是 remember 局部状态，无任何持久化。

## 复核命令

`git grep -n 'PasswordVisualTransformation\|MASKED_ENV_VALUE' -- app/src/main/kotlin` 命中即两形态在位；新增敏感值展示入口须命中其一。

## 限制

- 遮蔽是 UI 层展示控制；存储侧（SharedPreferences MODE_PRIVATE 明文）未改，属另一问题域（卡面证据已标注，不在本卡范围）。
- 眼睛切换交互属 Compose UI 行为，验证 = 编译 + 静态复核；真机交互未验证。
