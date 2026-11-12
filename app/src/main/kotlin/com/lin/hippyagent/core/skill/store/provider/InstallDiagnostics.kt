package com.lin.hippyagent.core.skill.store.provider

/**
 * 安装失败的统一诊断信息构造。
 *
 * 旧实现把异常信息裁成 [output.take(200)]，用户和日志都看不到真正的 stderr；
 * 这里保留 exit code、超时秒数、输出首尾关键行，完整输出仍由调用方写入 Timber。
 */
internal object InstallDiagnostics {

    /** 失败信息上限：足够容纳关键行，又不会把整段安装日志塞进 UI 提示。 */
    const val MAX_MESSAGE_CHARS = 4000

    /** 关键行默认保留条数（首尾各一半）。 */
    const val KEY_LINES = 30

    fun failureMessage(providerLabel: String, code: Int, output: String, timeoutMs: Long): String {
        val builder = StringBuilder()
        builder.append(providerLabel).append(" 安装失败 (exit=").append(code)
        if (code == -2) builder.append("，超时 ").append(timeoutMs / 1000).append("s")
        builder.append(')')
        guidance(code, output)?.let { builder.append("：").append(it) }
        val detail = keyLines(output)
        if (detail.isNotBlank()) {
            builder.append("\n--- 输出 ---\n").append(detail)
        }
        return builder.toString().take(MAX_MESSAGE_CHARS)
    }

    fun keyLines(output: String, maxLines: Int = KEY_LINES): String {
        val lines = output.lines().map { it.trimEnd() }.filter { it.isNotBlank() }
        if (lines.size <= maxLines) return lines.joinToString("\n")
        val head = lines.take(maxLines / 2)
        val omitted = lines.size - maxLines
        val tail = lines.takeLast(maxLines / 2)
        return (head + "…（省略 $omitted 行，完整输出见 Timber 日志）" + tail).joinToString("\n")
    }

    /**
     * 按已知失败模式给出可执行指引；无法归类时返回 null，让原始输出自己说话。
     */
    fun guidance(code: Int, output: String): String? {
        val lower = output.lowercase()
        return when {
            code == -1 -> "Linux 环境未就绪，请先在「设置 → 环境检查」完成初始化后重试"
            code == -2 -> "命令超时：请检查容器网络；skills.sh 首次克隆仓库可能耗时数分钟，" +
                "可在容器内提高 SKILLS_CLONE_TIMEOUT_MS 后重试"
            code == -3 -> "命令无法启动：请确认容器内存在 node/npx"
            lower.contains("no credentials found") || lower.contains("lhm register") ->
                "LobeHub 需要设备凭据：请先在容器终端执行 `npx -y @lobehub/market-cli register`（或 login），再重试"
            lower.contains("unsupported engine") || lower.contains("ebadengine") ||
                lower.contains("requires node") || lower.contains("node.js >=") ->
                "容器内 Node.js 版本过低：skills 需 Node ≥22.20、@lobehub/market-cli 需 ≥22，" +
                    "apt 源 nodejs 仅 v18；请改用 NodeSource 或官方二进制安装 Node 22 后重试"
            lower.contains("failed to clone") || lower.contains("skill_git_clone") ->
                "无法克隆 GitHub 仓库：请检查容器网络/代理，私有仓库需先配置凭据"
            else -> null
        }
    }
}
