package com.lin.hippyagent.core.eval

import com.lin.hippyagent.core.model.FunctionInfo
import com.lin.hippyagent.core.model.ModelCallRequest
import com.lin.hippyagent.core.model.ModelCallResponse
import com.lin.hippyagent.core.model.ModelChoice
import com.lin.hippyagent.core.model.ModelClient
import com.lin.hippyagent.core.model.ModelMessage
import com.lin.hippyagent.core.model.ModelStreamChoice
import com.lin.hippyagent.core.model.ModelStreamChunk
import com.lin.hippyagent.core.model.ModelUsage
import com.lin.hippyagent.core.model.ToolCallInfo
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

class ReplayScriptExhaustedException(
    scriptName: String,
    val callIndex: Int
) : IllegalStateException("回放脚本「$scriptName」在第 ${callIndex + 1} 次模型调用时已耗尽")

/**
 * 离线脚本化 Provider：实现 [ModelClient]，按 [ReplayScript] 顺序回放，**不发起任何网络请求**。
 *
 * 确定性来源：响应 id、工具调用 id、参数 JSON 键序全部由脚本下标与排序推导，
 * 不使用时间戳/随机数（与线上 Provider 的 `System.currentTimeMillis()` 风格刻意区隔）。
 */
class ScriptedReplayProvider(private val script: ReplayScript) : ModelClient {

    private var cursor = 0

    /** 已消费的脚本步数（用于断言脚本是否被完整消费）。 */
    val consumedSteps: Int get() = cursor

    override suspend fun chatCompletion(request: ModelCallRequest): ModelCallResponse {
        val index = cursor
        if (index >= script.steps.size) {
            throw ReplayScriptExhaustedException(script.name, index)
        }
        val step = script.steps[index]
        cursor = index + 1

        val message = when (step) {
            is ScriptedStep.Text -> ModelMessage(
                role = "assistant",
                content = step.text
            )
            is ScriptedStep.ToolCalls -> ModelMessage(
                role = "assistant",
                content = step.text,
                toolCalls = step.calls.mapIndexed { callIndex, scriptedCall ->
                    ToolCallInfo(
                        id = "call_${index}_$callIndex",
                        function = FunctionInfo(
                            name = scriptedCall.tool,
                            arguments = encodeArguments(scriptedCall.input)
                        )
                    )
                }
            )
        }

        return ModelCallResponse(
            id = "replay_${script.name}_$index",
            choices = listOf(
                ModelChoice(
                    index = 0,
                    message = message,
                    finishReason = if (step is ScriptedStep.ToolCalls) "tool_calls" else "stop"
                )
            ),
            usage = usageOf(step)
        )
    }

    override suspend fun chatCompletionStream(request: ModelCallRequest): Flow<ModelStreamChunk> = flow {
        val response = chatCompletion(request)
        val choice = response.choices.first()
        emit(
            ModelStreamChunk(
                id = response.id,
                choices = listOf(
                    ModelStreamChoice(
                        index = 0,
                        delta = choice.message,
                        finishReason = choice.finishReason
                    )
                )
            )
        )
    }

    override suspend fun testConnection(): Result<Unit> = Result.success(Unit)

    override suspend fun listModels(): List<String> = listOf(script.model)

    private fun usageOf(step: ScriptedStep): ModelUsage {
        val prompt = when (step) {
            is ScriptedStep.Text -> step.promptTokens
            is ScriptedStep.ToolCalls -> step.promptTokens
        }
        val completion = when (step) {
            is ScriptedStep.Text -> step.completionTokens
            is ScriptedStep.ToolCalls -> step.completionTokens
        }
        return ModelUsage(
            promptTokens = prompt,
            completionTokens = completion,
            totalTokens = prompt + completion
        )
    }
}

/** 确定性的参数 JSON：键排序后再序列化，避免 Map 迭代顺序影响断言。 */
internal fun encodeArguments(input: Map<String, Any?>): String =
    JsonObject(input.toSortedMap().mapValues { (_, value) -> value.toReplayJson() }).toString()

private fun Any?.toReplayJson(): JsonElement = when (this) {
    null -> JsonNull
    is JsonElement -> this
    is String -> JsonPrimitive(this)
    is Number -> JsonPrimitive(this)
    is Boolean -> JsonPrimitive(this)
    is Map<*, *> -> JsonObject(
        @Suppress("UNCHECKED_CAST")
        (this as Map<String, Any?>).toSortedMap().mapValues { (_, value) -> value.toReplayJson() }
    )
    is Collection<*> -> JsonArray(map { it.toReplayJson() })
    else -> JsonPrimitive(toString())
}
