---
id: f85ed15f-2209-4bad-bbf2-0fd4ce19f08e
slug: skill-scanner-severity-tiering-and-rollback-message
title: "技能安全扫描按文件类型分级与安装回滚文案口径"
revision: 1
scope: workspace
workspace_id: 3ec7cd0d-97e4-4693-982e-e7d5575c4c58
status: active
domain: infra
category: solved
landed: landed
sources:
  - source_id: "file:app/src/main/kotlin/com/lin/hippyagent/core/skill/SkillScanner.kt"
    source_type: file
    locator: app/src/main/kotlin/com/lin/hippyagent/core/skill/SkillScanner.kt
    captured_at: 1795019557667
    content_hash: 8790bc5a633077178cf79a1138e58af421c218d41da0121f125e5385ddafc047
  - source_id: "file:app/src/main/kotlin/com/lin/hippyagent/core/skill/install/SkillInstaller.kt"
    source_type: file
    locator: app/src/main/kotlin/com/lin/hippyagent/core/skill/install/SkillInstaller.kt
    captured_at: 1795019557667
    content_hash: 0e859350a8c745f0332ad707d52882641f617b4e9833225628f9a3a05b462395
  - source_id: "file:app/src/test/kotlin/com/lin/hippyagent/core/skill/SkillScannerSeverityTest.kt"
    source_type: file
    locator: app/src/test/kotlin/com/lin/hippyagent/core/skill/SkillScannerSeverityTest.kt
    captured_at: 1795019557667
    content_hash: 9ac5d3e3e868457902d87cbfbe2c7195fe6740431d876ff78dbb647e4b578c0f
  - source_id: "file:app/src/test/kotlin/com/lin/hippyagent/core/skill/install/SkillInstallerRollbackTest.kt"
    source_type: file
    locator: app/src/test/kotlin/com/lin/hippyagent/core/skill/install/SkillInstallerRollbackTest.kt
    captured_at: 1795019557667
    content_hash: 17672d665978b485419405b055881f7bdc7f3e800b0e9e3a60de338bd1c9c711
evidence:
  - source_id: "file:app/src/main/kotlin/com/lin/hippyagent/core/skill/SkillScanner.kt"
    locator: "app/src/main/kotlin/com/lin/hippyagent/core/skill/SkillScanner.kt:39-61,82-99,120-137"
  - source_id: "file:app/src/main/kotlin/com/lin/hippyagent/core/skill/install/SkillInstaller.kt"
    locator: "app/src/main/kotlin/com/lin/hippyagent/core/skill/install/SkillInstaller.kt:46-63,156-168"
  - source_id: "file:app/src/test/kotlin/com/lin/hippyagent/core/skill/SkillScannerSeverityTest.kt"
    locator: "app/src/test/kotlin/com/lin/hippyagent/core/skill/SkillScannerSeverityTest.kt:1-80"
  - source_id: "file:app/src/test/kotlin/com/lin/hippyagent/core/skill/install/SkillInstallerRollbackTest.kt"
    locator: "app/src/test/kotlin/com/lin/hippyagent/core/skill/install/SkillInstallerRollbackTest.kt:1-90"
  - source_id: "file:app/src/test/kotlin/com/lin/hippyagent/core/skill/SkillScannerSeverityTest.kt"
    locator: "cmd:./gradlew testDebugUnitTest --tests 'com.lin.hippyagent.core.skill.*' -> 14 个测试类全 failures=0（SkillScannerSeverityTest 6/6、SkillInstallerRollbackTest 2/2、存量 SkillInstallerTest 13/13 无回归）"
content_hash: 98ab8f46eae9d6e2671bad30209c6f7b01e8d176e11429aa1b1f92fe9f6daa03
expires_at: null
created_at: 1795019558562
updated_at: 1795019558562
created_by: swing-w3
updated_by: swing-w3
change_note: ""
---

## 结论

- 命令注入类规则（`eval(` / `system(` / `exec(` / 反引号替换等）severity 由文件类型决定：`SkillScanner.isExecutableSkillFile` 按扩展名白名单（sh/bash/zsh/py/js/mjs/cjs/ts/kt/kts/java/sql/ps1/bat/cmd/rb/go/pl）判可执行 → HIGH；md/txt/json/无扩展名等文档类 → MEDIUM，只记录不阻断安装。
- 数据外传启发式（curl/fetch/upload/webhook/ngrok 等）不论文件类型一律 MEDIUM，不再作为 HIGH 阻断依据。
- prompt_injection 规则恒为 HIGH，不因文档类型放松（边界要求）。
- HIGH（含 CRITICAL）命中时 `SkillInstaller.installFromZip` 删除已解压目录并返回 SecurityException；失败文案必须含「本次安装已回滚（目录已删除）」+ 每条命中的「[文件相对路径:行号] 规则类型: 原描述」。
- 命中条目的 file:line 归属在 `SkillInstaller.scanSkillDir` 统一注入（`it.copy(description=...)`），Scanner 本体保持纯内容判定、可独立复用。

## 复用要点

- 同类「内容启发式误杀」问题可套用同一模式：检测函数带 severity/上下文参数，阻断决策只看 severity，报告层补 file:line 定位。
- 扩展名白名单是唯一定义点（`SkillScanner.executableExtensions`），新增脚本类型只改这一处。

## 验证

`./gradlew testDebugUnitTest --tests 'com.lin.hippyagent.core.skill.*'`：SkillScannerSeverityTest 6/6（md curl 无 HIGH、py eval HIGH、文档 eval 降 MEDIUM、外传恒 MEDIUM、prompt injection 不放松、扩展名判定），SkillInstallerRollbackTest 2/2（HIGH 回滚删目录+文案含规则名与 run.py:行号；纯文档技能安装成功），存量 SkillInstallerTest 13/13 无回归；TEST-*.xml failures=0。
