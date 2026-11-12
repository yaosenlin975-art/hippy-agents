package com.lin.hippyagent.core.model

import android.content.Context
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import timber.log.Timber

/** 能力结论来源：离线目录命中 / 模型名规则推断。 */
enum class CapabilitySource {
    CATALOG,
    NAME
}

data class ModelCapabilities(
    val vision: Boolean,
    val tools: Boolean,
    val reasoning: Boolean,
    val contextWindow: Int?,
    val source: CapabilitySource
)

/**
 * assets 内离线能力目录条目。
 *
 * @param pattern 模型 id 通配（支持前缀/后缀 `*`，忽略大小写）
 * @param source 结论来源标记，起步数据统一 `name`（模型名规则结论）
 */
@Serializable
data class ModelCapabilityEntry(
    val pattern: String,
    val source: String = "name",
    val vision: Boolean = false,
    val tools: Boolean = true,
    val reasoning: Boolean = false,
    @SerialName("context_window") val contextWindow: Int? = null
)

/**
 * 离线模型能力目录（资产 `model_capabilities.json`）。
 *
 * 三段式探测的第一段：本地目录快照；未命中再由 [CapabilityDetector] 走模型名规则。
 * 运行时试探段尚未接入（按卡面口径仅做前两段）。
 */
class ModelCapabilityCatalog(private val entries: List<ModelCapabilityEntry>) {

    fun entries(): List<ModelCapabilityEntry> = entries

    /** 通配命中取最具体的一条（非通配字符最多者），同分取靠前条目。 */
    fun lookup(modelId: String): ModelCapabilityEntry? {
        if (modelId.isBlank()) return null
        return entries
            .filter { globMatches(it.pattern, modelId) }
            .maxByOrNull { entry -> entry.pattern.count { it != '*' } }
    }

    companion object {
        const val ASSET_NAME = "model_capabilities.json"

        private val json = Json { ignoreUnknownKeys = true }

        fun empty(): ModelCapabilityCatalog = ModelCapabilityCatalog(emptyList())

        fun fromJson(raw: String): ModelCapabilityCatalog = try {
            ModelCapabilityCatalog(json.decodeFromString<CatalogFile>(raw).models)
        } catch (e: Exception) {
            Timber.w(e, "Failed to parse model capability catalog")
            empty()
        }

        fun load(context: Context): ModelCapabilityCatalog = try {
            context.assets.open(ASSET_NAME).bufferedReader().use { fromJson(it.readText()) }
        } catch (e: Exception) {
            Timber.w(e, "Failed to load $ASSET_NAME")
            empty()
        }

        private fun globMatches(pattern: String, value: String): Boolean {
            val regex = buildString {
                append('^')
                for (ch in pattern) {
                    when (ch) {
                        '*' -> append(".*")
                        '?' -> append('.')
                        else -> {
                            if (ch in ".+()[]{}^$|\\") append('\\')
                            append(ch)
                        }
                    }
                }
                append('$')
            }
            return Regex(regex, RegexOption.IGNORE_CASE).matches(value)
        }
    }

    @Serializable
    private data class CatalogFile(
        val version: Int = 1,
        val models: List<ModelCapabilityEntry> = emptyList()
    )
}
