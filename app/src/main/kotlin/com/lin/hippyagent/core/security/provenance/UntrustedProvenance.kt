package com.lin.hippyagent.core.security.provenance

import java.util.concurrent.ConcurrentHashMap

/**
 * 「本轮读到过外部内容」的一条记录。
 *
 * 参考 mercury-agent/src/security/provenance.ts：turn 级暴露源记录，含命中隐藏指令的证据。
 */
data class UntrustedExposure(
    /** 人能读的来源，如 "web_fetch https://example.com/a"。 */
    val label: String,
    val toolName: String,
    /** 命中注入规则时记录规则 id 与片段；未命中为 null。 */
    val injectionRuleId: String? = null,
    val injectionSnippet: String? = null
) {
    /** 该来源里发现了「写给 AI 的指令」= 疑似注入，而不只是普通外部内容。 */
    val suspicious: Boolean get() = injectionRuleId != null
}

/** 某一轮对话的不可信内容快照（不可变，供出站判定使用）。 */
data class ProvenanceSnapshot(
    val sources: List<UntrustedExposure>,
    val suspicious: Boolean,
    val seenUrls: Set<String>
) {
    /** 读到过外部内容。 */
    val tainted: Boolean get() = sources.isNotEmpty()

    fun describe(): String = sources.take(3).joinToString("; ") { it.label }

    companion object {
        val EMPTY = ProvenanceSnapshot(emptyList(), false, emptySet())
    }
}

/**
 * 一轮对话的暴露记录。
 *
 * 线程安全：工具结果在 IO 协程里并行落账，出站判定在另一条协程里读取。
 * 每轮开始时由 Agent 主循环调用 [reset] 清空，避免上一轮的污染结论泄漏到新问题。
 */
class TurnProvenance(
    private val maxSources: Int = 12,
    private val maxSeenUrls: Int = 500
) {
    private val lock = Any()
    private val sources = LinkedHashMap<String, UntrustedExposure>()
    private val seenUrls = LinkedHashSet<String>()
    private var suspicious = false

    fun note(exposure: UntrustedExposure, urls: Collection<String> = emptyList()) {
        synchronized(lock) {
            if (exposure.suspicious) {
                // 带注入证据的来源排最前，审批文案优先展示
                val merged = LinkedHashMap<String, UntrustedExposure>()
                merged[exposure.label] = exposure
                sources.remove(exposure.label)
                merged.putAll(sources)
                sources.clear()
                sources.putAll(merged)
                if (sources.size > maxSources) {
                    val kept = LinkedHashMap<String, UntrustedExposure>()
                    sources.entries.take(maxSources).forEach { kept[it.key] = it.value }
                    sources.clear()
                    sources.putAll(kept)
                }
                suspicious = true
            } else if (sources.size < maxSources) {
                if (exposure.label !in sources) sources[exposure.label] = exposure
            }
            for (url in urls) {
                if (seenUrls.size >= maxSeenUrls) break
                seenUrls.add(url)
            }
        }
    }

    fun reset() {
        synchronized(lock) {
            sources.clear()
            seenUrls.clear()
            suspicious = false
        }
    }

    fun snapshot(): ProvenanceSnapshot = synchronized(lock) {
        ProvenanceSnapshot(sources.values.toList(), suspicious, seenUrls.toSet())
    }
}

/**
 * 按 session 保存当前轮次的暴露记录。
 * 主循环每轮 [reset]，工具链路只读快照。
 */
object ProvenanceTracker {
    private val sessions = ConcurrentHashMap<String, TurnProvenance>()

    fun forSession(sessionId: String): TurnProvenance =
        sessions.getOrPut(sessionId) { TurnProvenance() }

    fun snapshot(sessionId: String): ProvenanceSnapshot =
        sessions[sessionId]?.snapshot() ?: ProvenanceSnapshot.EMPTY

    fun reset(sessionId: String) {
        sessions[sessionId]?.reset()
    }

    fun remove(sessionId: String) {
        sessions.remove(sessionId)
    }
}
