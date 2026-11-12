package com.lin.hippyagent.core.tools

import com.lin.hippyagent.core.model.ModelToolDefinition
import timber.log.Timber

internal data class DeferredToolEntry(
    val name: String,
    val description: String,
    val definition: ModelToolDefinition
)

class DeferredToolRegistry {
    private val entries = mutableListOf<DeferredToolEntry>()

    // M16：无界 mutableMap 改有界 LRU（访问序，上限 MAX_CACHE_ENTRIES）
    private val regexCache = object : LinkedHashMap<String, Regex>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Regex>): Boolean =
            size > MAX_CACHE_ENTRIES
    }

    fun register(definition: ModelToolDefinition) {
        if (entries.any { it.name == definition.name }) return
        entries.add(DeferredToolEntry(
            name = definition.name,
            description = definition.description,
            definition = definition
        ))
    }

    fun search(query: String): List<ModelToolDefinition> {
        if (entries.isEmpty()) return emptyList()

        if (query.startsWith("select:")) {
            val names = query.removePrefix("select:").split(",").map { it.trim() }.toSet()
            return entries.filter { it.name in names }.take(MAX_RESULTS).map { it.definition }
        }

        if (query.startsWith("+")) {
            val parts = query.removePrefix("+").split(Regex("\\s+"), 2)
            val required = parts.getOrNull(0)?.lowercase() ?: return emptyList()
            val candidates = entries.filter { required in it.name.lowercase() }
            if (parts.size > 1) {
                if (!isPatternAllowed(parts[1])) return emptyList()
                val secondaryRegex = regexCache.getOrPut("score:${parts[1]}") {
                    compileSafely(parts[1])
                }
                val ranked = candidates.sortedByDescending { entry ->
                    secondaryRegex.findAll("${entry.name} ${entry.description}").count()
                }
                return ranked.take(MAX_RESULTS).map { it.definition }
            }
            return candidates.take(MAX_RESULTS).map { it.definition }
        }

        if (!isPatternAllowed(query)) return emptyList()
        val regex = regexCache.getOrPut(query) {
            compileSafely(query)
        }

        val scored = entries.mapNotNull { entry ->
            val searchable = "${entry.name} ${entry.description}"
            if (regex.containsMatchIn(searchable)) {
                val score = if (regex.containsMatchIn(entry.name)) 2 else 1
                score to entry
            } else null
        }.sortedByDescending { it.first }

        return scored.take(MAX_RESULTS).map { it.second.definition }
    }

    fun getDeferredNames(): Set<String> = entries.map { it.name }.toSet()

    fun clear() {
        entries.clear()
    }

    /** 测试观测用：当前缓存条目数 */
    internal fun cacheSize(): Int = regexCache.size

    /**
     * M16：LLM 传入的 query 在编译前做守卫——
     * 模式长度超限或粗判嵌套量词（ReDoS 形态）时拒绝编译，返回 false，调用方返回空结果并记日志。
     */
    private fun isPatternAllowed(pattern: String): Boolean {
        if (pattern.length > MAX_PATTERN_LENGTH) {
            Timber.w("DeferredToolRegistry: 模式过长(${pattern.length}>$MAX_PATTERN_LENGTH)，拒绝编译: ${pattern.take(64)}")
            return false
        }
        if (NESTED_QUANTIFIER_REGEX.containsMatchIn(pattern)) {
            Timber.w("DeferredToolRegistry: 粗判嵌套量词（疑似 ReDoS），拒绝编译: $pattern")
            return false
        }
        return true
    }

    private fun compileSafely(pattern: String): Regex {
        return try {
            Regex(pattern, RegexOption.IGNORE_CASE)
        } catch (_: Exception) {
            Regex(Regex.escape(pattern), RegexOption.IGNORE_CASE)
        }
    }

    companion object {
        const val MAX_RESULTS = 5
        internal const val MAX_PATTERN_LENGTH = 128
        internal const val MAX_CACHE_ENTRIES = 64

        // 粗判嵌套量词：量词字符(+ * }{n,m})紧邻组结束括号且组本身带量词，如 (a+)+ / (.*)* / (a{2,})*
        private val NESTED_QUANTIFIER_REGEX = Regex("[+*}]\\)[+*{]")
    }
}
