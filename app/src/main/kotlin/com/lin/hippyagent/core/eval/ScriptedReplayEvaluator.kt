package com.lin.hippyagent.core.eval

import com.lin.hippyagent.core.model.ModelCallRequest
import com.lin.hippyagent.core.model.ModelMessage

/**
 * 回放工具执行器：仅当脚本未提供录制结果时才调用，便于评测「同一脚本 + 同一工具实现」。
 */
fun interface ReplayToolInvoker {
    suspend fun invoke(toolName: String, arguments: String): String
}

data class ReplayTranscriptEntry(
    val role: String,
    val content: String,
    val toolCalls: List<String> = emptyList(),
    val toolCallId: String? = null
)

data class ReplayToolInvocation(
    val round: Int,
    val tool: String,
    val arguments: String,
    val result: String,
    val fromRecording: Boolean
)

data class ReplayUsage(
    val promptTokens: Int,
    val completionTokens: Int,
    val totalTokens: Int
)

data class ReplayRunResult(
    val scriptName: String,
    val model: String,
    val rounds: Int,
    val finalText: String,
    val transcript: List<ReplayTranscriptEntry>,
    val toolInvocations: List<ReplayToolInvocation>,
    val usage: ReplayUsage
)

/**
 * 脚本化回放评测执行器。
 *
 * - 模型侧只走 [ScriptedReplayProvider]（无网络）；
 * - 工具侧优先使用脚本里的录制结果，缺失时才交给 [toolInvoker]；
 * - 输出 [ReplayRunResult] 全部由脚本顺序推导，同一脚本重复运行应逐字段相等。
 */
class ScriptedReplayEvaluator(
    private val script: ReplayScript,
    private val toolInvoker: ReplayToolInvoker? = null
) {

    suspend fun run(maxRounds: Int = 8): ReplayRunResult {
        val provider = ScriptedReplayProvider(script)
        val messages = mutableListOf(ModelMessage(role = "user", content = script.userMessage))
        val transcript = mutableListOf(ReplayTranscriptEntry(role = "user", content = script.userMessage))
        val invocations = mutableListOf<ReplayToolInvocation>()
        var promptTokens = 0
        var completionTokens = 0

        for (round in 1..maxRounds) {
            val response = provider.chatCompletion(
                ModelCallRequest(model = script.model, messages = messages.toList())
            )
            response.usage?.let {
                promptTokens += it.promptTokens
                completionTokens += it.completionTokens
            }
            val choice = response.choices.firstOrNull()
                ?: throw IllegalStateException("回放脚本「${script.name}」第 $round 轮响应缺少 choices")
            val message = choice.message
            messages += message

            val toolCalls = message.toolCalls.orEmpty()
            if (toolCalls.isEmpty()) {
                transcript += ReplayTranscriptEntry(role = "assistant", content = message.content)
                return ReplayRunResult(
                    scriptName = script.name,
                    model = script.model,
                    rounds = round,
                    finalText = message.content,
                    transcript = transcript,
                    toolInvocations = invocations,
                    usage = ReplayUsage(
                        promptTokens = promptTokens,
                        completionTokens = completionTokens,
                        totalTokens = promptTokens + completionTokens
                    )
                )
            }

            transcript += ReplayTranscriptEntry(
                role = "assistant",
                content = message.content,
                toolCalls = toolCalls.map { it.function.name }
            )

            toolCalls.forEachIndexed { callIndex, toolCall ->
                val recorded = recordedResult(round, callIndex)
                val fromRecording = recorded != null
                val result = recorded ?: toolInvoker?.invoke(
                    toolCall.function.name,
                    toolCall.function.arguments
                ) ?: throw IllegalStateException(
                    "脚本「${script.name}」第 $round 轮工具 ${toolCall.function.name} 缺少录制结果，" +
                        "且未提供 ReplayToolInvoker"
                )
                invocations += ReplayToolInvocation(
                    round = round,
                    tool = toolCall.function.name,
                    arguments = toolCall.function.arguments,
                    result = result,
                    fromRecording = fromRecording
                )
                transcript += ReplayTranscriptEntry(
                    role = "tool",
                    content = result,
                    toolCallId = toolCall.id
                )
                messages += ModelMessage(
                    role = "tool",
                    content = result,
                    toolCallId = toolCall.id
                )
            }
        }
        throw IllegalStateException("回放脚本「${script.name}」超过 maxRounds=$maxRounds 仍未结束")
    }

    /** 第 [round] 轮对应脚本第 round-1 步；工具录制结果按调用顺序取。 */
    private fun recordedResult(round: Int, callIndex: Int): String? {
        val step = script.steps.getOrNull(round - 1)
        return (step as? ScriptedStep.ToolCalls)?.calls?.getOrNull(callIndex)?.result
    }
}
