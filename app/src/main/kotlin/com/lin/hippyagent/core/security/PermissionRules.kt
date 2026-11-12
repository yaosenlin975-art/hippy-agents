package com.lin.hippyagent.core.security

import java.util.concurrent.ConcurrentHashMap

/**
 * 权限规则引擎（移植自 opencode `Permission` / `Wildcard` / `shell/parse`）。
 *
 * 设计要点：
 * - 规则是 action × resource 的可解释集合，不再依赖「整串命令正则白名单」。
 * - 匹配取最后命中（[PermissionRuleEngine.evaluate]）；合并判定 deny 优先，其次 ask，全 allow 才放行。
 * - shell 命令按 [ShellCommandPolicy.splitSubcommands] 切分（与 d0821d29 的子命令拆分口径一致），
 *   再按「命令前 N 词 *」派生可持久化的授权模式；解析受限（命令替换 / heredoc / 未闭合引号 / 动态命令名）
 *   一律标 opaque，转人工审批，不写任何授权。
 */
enum class PermissionEffect {
    ALLOW,
    DENY,
    ASK
}

/**
 * 一条权限规则。
 *
 * @param action 动作，支持通配，如 `shell`、`fs.read`、`*`
 * @param resourcePattern 资源模式，支持 `*`/`?` 通配；以 ` *` 结尾时尾部参数可省略
 * @param effect 命中后的效果
 */
data class PermissionRule(
    val action: String,
    val resourcePattern: String,
    val effect: PermissionEffect
)

object PermissionAction {
    const val SHELL = "shell"
}

object PermissionRuleEngine {

    private val regexCache = ConcurrentHashMap<String, Regex>()

    /**
     * 通配匹配（与 opencode `Wildcard.match` 同语义）：
     * - 两侧 `\` 统一为 `/`；
     * - `*` 任意串、`?` 单字符，整体锚定；
     * - 模式以 ` *` 结尾时，尾部参数可整体省略（`git status *` 同时匹配 `git status`）。
     */
    fun match(pattern: String, value: String): Boolean =
        regexFor(pattern).matches(value.replace('\\', '/'))

    /** 规则集匹配取最后命中；无命中默认 ask（未知资源必须人工确认）。 */
    fun evaluate(action: String, resource: String, rules: List<PermissionRule>): PermissionRule =
        rules.lastOrNull { rule -> match(rule.action, action) && match(rule.resourcePattern, resource) }
            ?: PermissionRule(action, "*", PermissionEffect.ASK)

    /**
     * 多资源合并判定（与 opencode `evaluateInput` 同口径）：
     * 1. 任一命中的 deny 规则先结算 → deny，deny 覆盖任何 allow；
     * 2. 否则按最后命中取效果，任一资源 ask → ask；
     * 3. 全部 allow 才 allow。
     */
    fun decide(action: String, resources: List<String>, rules: List<PermissionRule>): PermissionEffect {
        val denied = rules.any { rule ->
            rule.effect == PermissionEffect.DENY &&
                match(rule.action, action) &&
                resources.any { match(rule.resourcePattern, it) }
        }
        if (denied) return PermissionEffect.DENY

        val effects = resources.map { evaluate(action, it, rules).effect }
        return if (effects.any { it == PermissionEffect.ASK }) PermissionEffect.ASK else PermissionEffect.ALLOW
    }

    private fun regexFor(pattern: String): Regex = regexCache.getOrPut(pattern) {
        val body = buildString {
            for (ch in pattern.replace('\\', '/')) {
                when (ch) {
                    '*' -> append(".*")
                    '?' -> append('.')
                    else -> {
                        if (ch in ".+()[]{}^$|") append('\\')
                        append(ch)
                    }
                }
            }
        }
        val adjusted = if (body.endsWith(" .*")) body.dropLast(3) + "( .*)?" else body
        Regex("^$adjusted$", RegexOption.DOT_MATCHES_ALL)
    }
}

/**
 * shell 命令解析结果。
 *
 * [opaqueReason] 非空表示解析器无法可靠理解该命令（命令替换、heredoc、未闭合引号、动态命令名），
 * 此时 [segments] / [savePatterns] 不作为授权依据，调用方必须转人工。
 */
data class ShellCommandPlan(
    val segments: List<String>,
    val opaqueReason: String? = null,
    val savePatterns: List<String> = emptyList()
) {
    val isOpaque: Boolean get() = opaqueReason != null
}

object ShellPermissionPlanner {

    /** 命令 → 稳定前缀词数（opencode `shell/parse.ts` 的 ARITY 子集）。 */
    private val ARITY: Map<String, Int> = mapOf(
        "cat" to 1, "cd" to 1, "chmod" to 1, "chown" to 1, "cp" to 1, "echo" to 1,
        "env" to 1, "export" to 1, "grep" to 1, "kill" to 1, "killall" to 1, "ln" to 1,
        "ls" to 1, "mkdir" to 1, "mv" to 1, "ps" to 1, "pwd" to 1, "rm" to 1, "rmdir" to 1,
        "sleep" to 1, "source" to 1, "tail" to 1, "touch" to 1, "unset" to 1, "which" to 1,
        "bun" to 2, "bun run" to 3, "bun x" to 3,
        "cargo" to 2, "cargo add" to 3, "cargo run" to 3,
        "docker" to 2, "docker compose" to 3, "docker container" to 3,
        "git" to 2, "git config" to 3, "git remote" to 3, "git stash" to 3,
        "go" to 2, "gradle" to 2, "kubectl" to 2, "make" to 2, "mvn" to 2,
        "npm" to 2, "npm exec" to 3, "npm init" to 3, "npm run" to 3, "npm view" to 3,
        "npx" to 2, "pip" to 2, "pipenv" to 2, "pnpm" to 2, "pnpm dlx" to 3,
        "pnpm exec" to 3, "pnpm run" to 3, "poetry" to 2, "python" to 2, "python3" to 2,
        "yarn" to 2, "yarn dlx" to 3, "yarn run" to 3, "systemctl" to 2, "terraform" to 2
    )

    private const val MAX_PREFIX_WORDS = 3

    fun analyze(command: String): ShellCommandPlan {
        val trimmed = command.trim()
        if (trimmed.isEmpty()) return ShellCommandPlan(emptyList(), opaqueReason = "empty-command")

        opaqueReason(trimmed)?.let { return ShellCommandPlan(emptyList(), opaqueReason = it) }

        val segments = ShellCommandPolicy.splitSubcommands(trimmed)
        if (segments.isEmpty()) return ShellCommandPlan(emptyList(), opaqueReason = "empty-command")

        val patterns = segments.map { prefixPattern(it) }
        if (patterns.any { it == null }) {
            return ShellCommandPlan(segments, opaqueReason = "unparsable-word")
        }
        return ShellCommandPlan(segments, savePatterns = patterns.filterNotNull())
    }

    /**
     * 用户选择「始终允许」时派生持久授权模式，如 `git status --short` → `git status *`。
     * opaque 命令返回空列表：解析不可靠时不写授权，下次仍需人工确认。
     */
    fun deriveRules(command: String): List<PermissionRule> {
        val plan = analyze(command)
        if (plan.isOpaque || plan.savePatterns.isEmpty()) return emptyList()
        return plan.savePatterns.map { PermissionRule(PermissionAction.SHELL, it, PermissionEffect.ALLOW) }
    }

    /** 最小 shell 词法：按空白切词，保留单双引号内的空白；未闭合引号返回 null。 */
    fun tokenize(segment: String): List<String>? {
        val words = mutableListOf<String>()
        val current = StringBuilder()
        var quote: Char? = null
        var started = false
        for (ch in segment) {
            if (quote != null) {
                if (ch == quote) quote = null else current.append(ch)
                continue
            }
            when {
                ch == '\'' || ch == '"' -> {
                    quote = ch
                    started = true
                }
                ch.isWhitespace() -> {
                    if (started) {
                        words.add(current.toString())
                        current.clear()
                        started = false
                    }
                }
                else -> {
                    current.append(ch)
                    started = true
                }
            }
        }
        if (quote != null) return null
        if (started) words.add(current.toString())
        return words
    }

    private fun prefixPattern(segment: String): String? {
        val words = tokenize(segment)
        if (words.isNullOrEmpty()) return null
        // 动态命令名（如 $CMD args）无法静态判定资源，按 opaque 处理
        if (words[0].startsWith("$")) return null
        val length = prefixLength(words)
        return words.take(length).joinToString(" ") + " *"
    }

    private fun prefixLength(words: List<String>): Int {
        for (length in minOf(words.size, MAX_PREFIX_WORDS) downTo 1) {
            val arity = ARITY[words.take(length).joinToString(" ")]
            if (arity != null) return minOf(arity, words.size)
        }
        return 1
    }

    private fun opaqueReason(command: String): String? = when {
        '`' in command -> "command-substitution"
        "\$(" in command -> "command-substitution"
        "<<" in command -> "heredoc"
        command.count { it == '\'' } % 2 != 0 -> "unterminated-quote"
        command.count { it == '"' } % 2 != 0 -> "unterminated-quote"
        else -> null
    }
}

/** 持久化编码：`action|resource|effect`；resource 允许包含 `|`，按首尾分隔符解析。 */
object PermissionRuleCodec {

    fun encode(rule: PermissionRule): String =
        "${rule.action}|${rule.resourcePattern}|${rule.effect.name.lowercase()}"

    fun decode(raw: String): PermissionRule? {
        val first = raw.indexOf('|')
        val last = raw.lastIndexOf('|')
        if (first <= 0 || last <= first) return null
        val action = raw.substring(0, first)
        val resource = raw.substring(first + 1, last)
        if (resource.isBlank()) return null
        val effect = PermissionEffect.entries.firstOrNull {
            it.name.equals(raw.substring(last + 1), ignoreCase = true)
        } ?: return null
        return PermissionRule(action, resource, effect)
    }
}
