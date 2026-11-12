package com.lin.hippyagent.core.eval

/**
 * Provider 脚本化回放脚本（参考 refs/mercury-agent 的 `src/eval/fixture.ts`）。
 *
 * 设计取舍：
 * - 脚本是纯数据，一次模型调用对应一个 [ScriptedStep]；
 * - 工具调用的「录制结果」跟着调用走（[ScriptedToolCall.result]），回放时不再执行真实工具；
 * - 所有 id/顺序均由脚本位置推导，不掺时间戳或随机数，保证两次回放逐字段一致。
 */
data class ReplayScript(
    val name: String,
    val userMessage: String,
    val steps: List<ScriptedStep>,
    val model: String = "scripted-model"
)

sealed interface ScriptedStep {
    data class Text(
        val text: String,
        val promptTokens: Int = 12,
        val completionTokens: Int = 8
    ) : ScriptedStep

    data class ToolCalls(
        val calls: List<ScriptedToolCall>,
        val text: String = "",
        val promptTokens: Int = 12,
        val completionTokens: Int = 8
    ) : ScriptedStep
}

/**
 * 一次脚本化工具调用。
 * [result] 非空表示「录制结果」，回放时直接使用、不执行真实工具。
 */
data class ScriptedToolCall(
    val tool: String,
    val input: Map<String, Any?> = emptyMap(),
    val result: String? = null
)

fun textStep(text: String): ScriptedStep.Text = ScriptedStep.Text(text)

fun toolStep(vararg calls: ScriptedToolCall): ScriptedStep.ToolCalls =
    ScriptedStep.ToolCalls(calls.toList())

fun call(tool: String, input: Map<String, Any?> = emptyMap(), result: String? = null): ScriptedToolCall =
    ScriptedToolCall(tool = tool, input = input, result = result)
