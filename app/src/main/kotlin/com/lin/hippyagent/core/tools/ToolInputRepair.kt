package com.lin.hippyagent.core.tools

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import timber.log.Timber

/**
 * 工具入参容错修复（移植 opencode `tool-input-repair` 的思路）。
 *
 * 离线小模型常见的 JSON 写法差异：整段参数被包成字符串（双重编码）、单引号、尾逗号、
 * 未加引号的键、Markdown 代码围栏。先按原始文本解析；失败再做修复重试，
 * 最后按工具 inputSchema 做基础类型归一（string/integer/boolean）。
 */
object ToolInputRepair {

    private val codeFence = Regex("^```[a-zA-Z]*\\s*\\n([\\s\\S]*?)\\n?```\\s*$")
    private val trailingComma = Regex(",\\s*([}\\]])")
    private val bareKey = Regex("([{,]\\s*)([A-Za-z_][A-Za-z0-9_.-]*)\\s*:")

    /**
     * 解析工具参数；不可修复时返回空 Map（与既有调用方行为一致：按缺参处理）。
     */
    fun parse(argumentsJson: String, definition: ToolDefinition? = null): Map<String, Any> {
        val obj = parseObject(argumentsJson) ?: return emptyMap()
        return coerce(obj, definition)
    }

    /** 解析为 JsonObject；失败返回 null。 */
    fun parseObject(argumentsJson: String): JsonObject? {
        val raw = argumentsJson.trim()
        if (raw.isEmpty()) return null

        val unfenced = codeFence.find(raw)?.groupValues?.get(1)?.trim() ?: raw
        tryParseObject(unfenced)?.let { return it }

        // 双重编码：整段是一个 JSON 字符串，内容才是参数对象
        (runCatching { Json.parseToJsonElement(unfenced) }.getOrNull() as? JsonPrimitive)
            ?.takeIf { it.isString }
            ?.let { tryParseObject(it.content) }
            ?.let { return it }

        // 常见写法差异修复
        val repaired = repairSyntax(unfenced)
        if (repaired != unfenced) {
            tryParseObject(repaired)?.let { return it }
        }
        Timber.w("Tool arguments unrecoverable: ${unfenced.take(200)}")
        return null
    }

    /** 修复单引号 / 尾逗号 / 未加引号键，返回修复后的文本（可能仍未成功）。 */
    fun repairSyntax(raw: String): String {
        val quoted = convertSingleQuotes(raw)
        val noTrailing = trailingComma.replace(quoted) { match -> match.groupValues[1] }
        return bareKey.replace(noTrailing) { match ->
            "${match.groupValues[1]}\"${match.groupValues[2]}\":"
        }
    }

    /** 按 inputSchema 的声明类型归一参数值。 */
    fun coerce(obj: JsonObject, definition: ToolDefinition?): Map<String, Any> =
        obj.mapValues { (key, value) -> coerceValue(value, definition?.parameters?.get(key)?.type) }

    private fun coerceValue(value: JsonElement, declaredType: String?): Any {
        val type = declaredType?.lowercase()
        return when (value) {
            is JsonNull -> "null"
            is JsonPrimitive -> primitiveToAny(value, type)
            is JsonObject, is JsonArray -> value.toString()
        }
    }

    private fun primitiveToAny(value: JsonPrimitive, type: String?): Any {
        val content = value.content
        if (value.isString) {
            return when (type) {
                "integer", "int", "long", "number", "float", "double" ->
                    content.toLongOrNull() ?: content.toDoubleOrNull() ?: content
                "boolean", "bool" -> content.toBooleanStrictOrNull() ?: content
                else -> content
            }
        }
        return when {
            content == "true" -> if (type.isStringType()) content else true
            content == "false" -> if (type.isStringType()) content else false
            type.isStringType() -> content
            else -> content.toLongOrNull() ?: content.toDoubleOrNull() ?: content
        }
    }

    private fun String?.isStringType(): Boolean =
        this == "string" || this == "str" || this == "text"

    private fun tryParseObject(raw: String): JsonObject? =
        runCatching { Json.parseToJsonElement(raw) }.getOrNull() as? JsonObject

    /** 把 JSON 里未转义的单引号字符串改写为双引号字符串（双引号内的内容不处理）。 */
    private fun convertSingleQuotes(input: String): String {
        val out = StringBuilder(input.length)
        var index = 0
        var inDouble = false
        while (index < input.length) {
            val ch = input[index]
            when {
                ch == '"' && (index == 0 || input[index - 1] != '\\') -> {
                    inDouble = !inDouble
                    out.append(ch)
                    index++
                }
                ch == '\'' && !inDouble -> {
                    out.append('"')
                    index++
                    while (index < input.length && input[index] != '\'') {
                        if (input[index] == '"') out.append('\\')
                        out.append(input[index])
                        index++
                    }
                    out.append('"')
                    index++
                }
                else -> {
                    out.append(ch)
                    index++
                }
            }
        }
        return out.toString()
    }
}
