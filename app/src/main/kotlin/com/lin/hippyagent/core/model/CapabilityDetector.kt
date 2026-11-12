package com.lin.hippyagent.core.model

/**
 * 离线模型能力探测（移植 opencode `models-dev` + `model-compatibility` 的分层思路）。
 *
 * 三段式：本地能力目录 → 名称规则 → 运行时试探。
 * 当前只落地前两段（运行时试探需要真实多模态请求，按卡面口径暂不接入）。
 */
class CapabilityDetector(
    private val catalog: ModelCapabilityCatalog = ModelCapabilityCatalog.empty()
) {

    fun detect(modelId: String): ModelCapabilities {
        catalog.lookup(modelId)?.let { entry ->
            return ModelCapabilities(
                vision = entry.vision,
                tools = entry.tools,
                reasoning = entry.reasoning,
                contextWindow = entry.contextWindow,
                source = CapabilitySource.CATALOG
            )
        }
        return nameHeuristic(modelId)
    }

    companion object {
        private val visionRegex = Regex(
            "(?i)(vision|vl|gemini|qwen-vl|gpt-4o|claude-3|llava|minicpm-v|internvl|pixtral|moondream|flash-image|image-preview)"
        )
        private val reasoningRegex = Regex(
            "(?i)(reasoning|thinking|thinker|qwq|deepseek-r1|\\bo1\\b|-r1\\b)"
        )
        private val nonChatRegex = Regex(
            "(?i)(embed|rerank|whisper|tts|speech|audio)"
        )

        /**
         * 名称规则兜底：目录未命中时按模型名推断，来源标记 [CapabilitySource.NAME]。
         * 未知模型只给出保守结论（无视觉 / 非工具模型才关闭 tools），不猜上下文窗口。
         */
        fun nameHeuristic(modelId: String): ModelCapabilities = ModelCapabilities(
            vision = visionRegex.containsMatchIn(modelId),
            tools = !nonChatRegex.containsMatchIn(modelId),
            reasoning = reasoningRegex.containsMatchIn(modelId),
            contextWindow = null,
            source = CapabilitySource.NAME
        )
    }
}
