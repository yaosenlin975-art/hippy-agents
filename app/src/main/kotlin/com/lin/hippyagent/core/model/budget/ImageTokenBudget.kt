package com.lin.hippyagent.core.model.budget

import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 视觉档位：按模型族决定单图最长边与 token 估算。
 * 参考 mercury-agent/src/core/vision-profile.ts（1024 / 768 两档）。
 */
enum class VisionProfile(val maxEdge: Int, val tokensPerImage: Int, val supportsImages: Boolean) {
    /** 云端大模型族：单图最长边 1024。 */
    HIGH(1024, 765, true),

    /** 端侧/小模型：单图最长边 768。 */
    STANDARD(768, 425, true),

    /** 纯文本模型：不注入任何图片。 */
    NONE(0, 0, false);

    fun scaledEdge(width: Int, height: Int): Int {
        if (!supportsImages) return 0
        val longest = max(width, height)
        return if (longest <= 0) maxEdge else minOf(maxEdge, longest)
    }

    companion object {
        private val HIGH_FAMILIES = listOf("gpt-4o", "gpt-4.1", "gemini", "claude-3", "claude-4", "pixtral")
        private val ALL_FAMILIES = HIGH_FAMILIES + listOf("qwen-vl", "qwen2-vl", "glm-4v", "internvl", "llava", "vision")

        fun forModel(modelName: String): VisionProfile {
            val name = modelName.lowercase()
            if (ALL_FAMILIES.none { name.contains(it) }) return NONE
            return if (HIGH_FAMILIES.any { name.contains(it) }) HIGH else STANDARD
        }
    }
}

data class BudgetImage(
    val id: String,
    val attachmentPath: String,
    val width: Int = 0,
    val height: Int = 0
)

data class BudgetMessage(
    val id: String,
    val role: String,
    val text: String,
    val images: List<BudgetImage> = emptyList()
)

data class UnloadedImage(
    val messageId: String,
    val imageId: String,
    val placeholder: String
)

data class ImageBudgetResult(
    val messages: List<BudgetMessage>,
    /** 被剥离的图片与替换进文本的占位符（含可读附件路径）。 */
    val unloaded: List<UnloadedImage>,
    val keptImages: Int,
    val textTokens: Int,
    val imageTokens: Int,
    val totalTokens: Int,
    val budget: Int,
    /** 卸完图后文本仍超出的部分，交给文本截断环节。 */
    val textOverflowTokens: Int,
    /** 保留下来的每张图的缩放后最长边，用来证明按档位缩放。 */
    val scaledEdges: Map<String, Int>
) {
    val withinBudget: Boolean get() = totalTokens <= budget
}

/**
 * 图文共享 token 预算与旧图卸载。
 *
 * 规则（参考 deepseek-harness spill-policy + compaction-image-offload、mercury payload-policy）：
 * 1. 文本与图片计入同一预算；总量 = 文本 tokens + 保留图片 tokens。
 * 2. 只保留最新 [keepLatest] 张图，更旧的换成占位符 + 可读附件路径。
 * 3. 仍超预算时继续从最旧的保留图开始卸，而不是先截文本；文本原样保留，
 *    剩余缺口通过 [ImageBudgetResult.textOverflowTokens] 交给文本环节。
 * 4. 模型不支持图片时一张都不注入。
 */
class ImageBudgetPolicy(
    private val budget: Int,
    private val keepLatest: Int = 2,
    private val profile: VisionProfile = VisionProfile.HIGH,
    private val textTokens: (String) -> Int = ::estimateTextTokens
) {

    fun apply(messages: List<BudgetMessage>): ImageBudgetResult {
        val textTokensBefore = messages.sumOf { textTokens(it.text) }
        val orderedImages = messages.flatMap { m -> m.images.map { m.id to it } }

        val keep = if (profile.supportsImages) {
            orderedImages.takeLast(keepLatest.coerceAtLeast(0))
                .map { it.second.id }
                .toMutableSet()
        } else {
            mutableSetOf()
        }

        var imageTokens = keep.size * profile.tokensPerImage
        var total = textTokensBefore + imageTokens

        // 超预算：先卸图（最旧的优先），文本不动
        while (total > budget && keep.isNotEmpty()) {
            val oldestKept = orderedImages.first { it.second.id in keep }
            keep.remove(oldestKept.second.id)
            imageTokens = keep.size * profile.tokensPerImage
            total = textTokensBefore + imageTokens
        }

        val unloaded = mutableListOf<UnloadedImage>()
        val scaledEdges = mutableMapOf<String, Int>()
        val rebuilt = messages.map { msg ->
            if (msg.images.isEmpty()) return@map msg
            val keptHere = msg.images.filter { it.id in keep }
            for (img in keptHere) {
                scaledEdges[img.id] = profile.scaledEdge(img.width, img.height)
            }
            val placeholders = msg.images.filterNot { it.id in keep }.map { img ->
                val placeholder = "[图片已卸载: ${img.attachmentPath}]"
                unloaded.add(UnloadedImage(messageId = msg.id, imageId = img.id, placeholder = placeholder))
                placeholder
            }
            if (placeholders.isEmpty()) {
                msg
            } else {
                msg.copy(
                    text = (msg.text + "\n" + placeholders.joinToString("\n")).trim(),
                    images = keptHere
                )
            }
        }

        return ImageBudgetResult(
            messages = rebuilt,
            unloaded = unloaded,
            keptImages = keep.size,
            textTokens = textTokensBefore,
            imageTokens = imageTokens,
            totalTokens = total,
            budget = budget,
            textOverflowTokens = max(0, textTokensBefore - budget),
            scaledEdges = scaledEdges
        )
    }

    companion object {
        /** 与 TokenEstimator 相同的 UTF-8 字节 / 4 口径，不依赖 core/context。 */
        fun estimateTextTokens(text: String): Int {
            if (text.isEmpty()) return 0
            return (text.toByteArray(Charsets.UTF_8).size / 4.0f).roundToInt()
        }
    }
}

private fun estimateTextTokens(text: String): Int = ImageBudgetPolicy.estimateTextTokens(text)
