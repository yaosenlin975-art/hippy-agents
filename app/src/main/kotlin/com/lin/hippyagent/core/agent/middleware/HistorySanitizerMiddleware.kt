package com.lin.hippyagent.core.agent.middleware

import com.lin.hippyagent.core.model.ModelMessage
import timber.log.Timber

/**
 * 发送前的历史修复：tool_use/tool_result 配对 + 污染字符剥离。
 *
 * 来源：refs/X-OmniClaw/app/src/main/java/com/shijing/xomniclaw/agent/session/HistorySanitizer.kt
 *
 * 修复顺序：
 * 1. 丢弃 orphan tool 结果（没有对应 tool_call 的游离结果）
 * 2. 回填 displaced 结果（被 user/system 消息隔开的 tool 结果，挪回对应 assistant 之后）
 * 3. 缺失结果插 synthetic error（保证每个 tool_call 都有结果）
 *
 * 剥离：模型泄漏的 `<|...|>` / `<｜...｜>` 控制符、`<think>` 标签，
 * 以及本应用写入历史时包裹的 `⋞thinking⋟` 前缀（AgentToolExecution 写入格式）。
 *
 * 幂等：同一输入重复运行，消息数与内容不变。
 */
class HistorySanitizerMiddleware : AgentMiddleware {

    override val priority: Int = PRIORITY
    override val name: String = NAME

    data class Report(
        val added: Int = 0,
        val droppedOrphans: Int = 0,
        val droppedDuplicates: Int = 0,
        val displaced: Int = 0,
        val stripped: Int = 0
    ) {
        val changed: Boolean
            get() = added + droppedOrphans + droppedDuplicates + displaced + stripped > 0
    }

    override fun beforeModel(context: MiddlewareContext): MiddlewareResult {
        val report = sanitize(context.messages)
        if (!report.changed) return MiddlewareResult.Continue
        Timber.d(
            "HistorySanitizer: added=%d orphans=%d duplicates=%d displaced=%d stripped=%d",
            report.added,
            report.droppedOrphans,
            report.droppedDuplicates,
            report.displaced,
            report.stripped
        )
        return MiddlewareResult.Modify(context.messages.toList())
    }

    internal fun sanitize(messages: MutableList<ModelMessage>): Report {
        val stripped = stripPollution(messages)
        val pairing = repairPairing(messages)
        return pairing.copy(stripped = stripped)
    }

    // ---- 污染字符剥离 ----

    private fun stripPollution(messages: MutableList<ModelMessage>): Int {
        var stripped = 0
        for (i in messages.indices) {
            val msg = messages[i]
            if (msg.role != "assistant") continue
            val cleaned = stripPollutionFromText(msg.content)
            if (cleaned == msg.content) continue
            val content = if (cleaned.isBlank() && msg.toolCalls.isNullOrEmpty()) {
                THINKING_REMOVED_PLACEHOLDER
            } else {
                cleaned
            }
            messages[i] = msg.copy(content = content)
            stripped++
        }
        return stripped
    }

    private fun stripPollutionFromText(text: String): String {
        if (text.isEmpty()) return text
        var result = text
        var changed = false

        if (result.contains('<')) {
            val withoutControl = CONTROL_TOKEN_RE.replace(result, " ")
            if (withoutControl != result) {
                result = withoutControl
                changed = true
            }
            val withoutThinking = THINKING_TAG_RE.replace(result, "")
            if (withoutThinking != result) {
                result = withoutThinking
                changed = true
            }
        }

        if (result.contains('⋞')) {
            val withoutWrapper = REASONING_WRAPPER_RE.replace(result, "")
            if (withoutWrapper != result) {
                result = withoutWrapper
                changed = true
            }
        }

        if (!changed) return text
        if (result.contains("  ")) result = MULTI_SPACE_RE.replace(result, " ")
        return result.trim()
    }

    // ---- 配对修复 ----

    private fun repairPairing(messages: MutableList<ModelMessage>): Report {
        val out = ArrayList<ModelMessage>(messages.size)
        val seenResultIds = mutableSetOf<String>()
        var added = 0
        var droppedOrphans = 0
        var droppedDuplicates = 0
        var displaced = 0

        var i = 0
        while (i < messages.size) {
            val msg = messages[i]

            // 不在任何 assistant 调用之后的游离结果：见过 id 视为重复，否则孤儿
            if (msg.role == "tool") {
                val id = msg.toolCallId
                if (id != null && id in seenResultIds) droppedDuplicates++ else droppedOrphans++
                i++
                continue
            }

            val toolCalls = msg.toolCalls
            if (msg.role != "assistant" || toolCalls.isNullOrEmpty()) {
                out.add(msg)
                i++
                continue
            }

            val calledIds = toolCalls.map { it.id }.toSet()
            val resultsById = mutableMapOf<String, ModelMessage>()
            val remainder = mutableListOf<ModelMessage>()
            var sawRemainder = false
            var moved = false

            var j = i + 1
            while (j < messages.size && messages[j].role != "assistant") {
                val next = messages[j]
                if (next.role == "tool") {
                    val id = next.toolCallId
                    when {
                        id == null || id !in calledIds -> droppedOrphans++
                        id in seenResultIds || resultsById.containsKey(id) -> droppedDuplicates++
                        else -> {
                            // 结果出现在 user/system 消息之后 = 被隔开，需要回填
                            if (sawRemainder) moved = true
                            resultsById[id] = next
                        }
                    }
                } else {
                    // 非 tool 消息（user/system）暂存，结果归位后再放回
                    remainder.add(next)
                    sawRemainder = true
                }
                j++
            }

            out.add(msg)
            if (moved) displaced++

            // 按 tool_call 顺序输出结果；缺失的补 synthetic error
            for (tc in toolCalls) {
                if (tc.id.isBlank()) continue
                val existing = resultsById[tc.id]
                seenResultIds.add(tc.id)
                if (existing != null) {
                    out.add(existing)
                } else {
                    out.add(
                        ModelMessage(
                            role = "tool",
                            content = MISSING_RESULT_PLACEHOLDER,
                            name = tc.function.name.ifBlank { "unknown" },
                            toolCallId = tc.id
                        )
                    )
                    added++
                }
            }

            out.addAll(remainder)
            i = j
        }

        messages.clear()
        messages.addAll(out)
        return Report(
            added = added,
            droppedOrphans = droppedOrphans,
            droppedDuplicates = droppedDuplicates,
            displaced = displaced
        )
    }

    companion object {
        const val PRIORITY = 10
        const val NAME = "history_sanitizer"

        private const val MISSING_RESULT_PLACEHOLDER =
            "[History repaired] tool call did not return a result; inserted synthetic error result."
        private const val THINKING_REMOVED_PLACEHOLDER = "(thinking content removed)"

        /** 模型泄漏的控制符：<|...|> 与全角 <｜...｜> */
        private val CONTROL_TOKEN_RE = Regex("<[|｜][^|｜]*[|｜]>")

        /** thinking 标签：<think>...</think> / <thinking>...</thinking> */
        private val THINKING_TAG_RE = Regex("<think(?:ing)?>[\\s\\S]*?</think(?:ing)?>", RegexOption.IGNORE_CASE)

        /** 本应用写入历史时包裹的 thinking 前缀：⋞reasoning⋟\n */
        private val REASONING_WRAPPER_RE = Regex("⋞[\\s\\S]*?⋟\\n?")

        private val MULTI_SPACE_RE = Regex("  +")
    }
}
