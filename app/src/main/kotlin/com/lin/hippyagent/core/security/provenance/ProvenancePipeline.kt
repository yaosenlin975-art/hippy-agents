package com.lin.hippyagent.core.security.provenance

import com.lin.hippyagent.core.security.injection.InjectionDetector

/**
 * 溯源链路：工具结果落账 → 出站判定。
 *
 * Agent 主循环只需在这两个位置各调一次，保证「不可信内容」标记能一路传到出站动作：
 * 1. 每次工具执行完：[observeToolResult]
 * 2. 每次工具执行前：[beforeToolCall]
 */
object ProvenancePipeline {

    data class InjectionHit(val ruleId: String, val snippet: String)

    /**
     * 记录一次工具结果。只有 SOURCE 类工具的结果算外部内容。
     * 已由 InputGuard 扫过的调用可传入 [knownHit] 复用结果，避免重复扫描。
     */
    fun observeToolResult(
        toolName: String,
        arguments: Map<String, Any>?,
        resultText: String,
        provenance: TurnProvenance,
        knownHit: InjectionHit? = null
    ) {
        if (!ToolTierClassifier.isSourceTool(toolName)) return
        if (resultText.isEmpty()) return
        val hit = knownHit ?: InjectionDetector
            .detect(resultText, InjectionDetector.DetectionResult.Source.TOOL_OUTPUT)
            ?.let { InjectionHit(it.ruleId, it.matchedSnippet) }
        provenance.note(
            UntrustedExposure(
                label = describeSource(toolName, arguments),
                toolName = toolName,
                injectionRuleId = hit?.ruleId,
                injectionSnippet = hit?.snippet
            ),
            urls = ExfilHeuristics.extractUrls(resultText)
        )
    }

    fun beforeToolCall(
        toolName: String,
        arguments: Map<String, Any>,
        provenance: TurnProvenance,
        config: ProvenanceConfig = ProvenanceConfig()
    ): GateDecision = OutboundGuard.decide(toolName, arguments, provenance.snapshot(), config)

    fun describeSource(toolName: String, arguments: Map<String, Any>?): String {
        val what = listOf("file_path", "path", "url", "query", "uri", "command")
            .firstNotNullOfOrNull { key -> (arguments?.get(key) as? String)?.takeIf { it.isNotBlank() } }
        val shown = what?.replace(Regex("""\s+"""), " ")?.take(120)
        return if (shown.isNullOrEmpty()) toolName else "$shown ($toolName)"
    }
}
