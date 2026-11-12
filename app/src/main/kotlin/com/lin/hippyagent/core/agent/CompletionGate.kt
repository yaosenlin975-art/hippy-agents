package com.lin.hippyagent.core.agent

/** 完成判定结论：UNVERIFIED 是独立状态，不与失败混用。 */
enum class CompletionVerdict {
    /** 有变更且验证通过，或纯对话轮（门禁不介入） */
    COMPLETED,

    /** 执行轮有变更但未验证（未跑验证或验证失败） */
    UNVERIFIED,

    /** 执行轮只输出文字、没有任何工具动作 */
    NARRATION_ONLY,

    /** 迭代步数耗尽，任务未完成 */
    STEPS_EXHAUSTED,

    /** 流被截断（超时/长度上限），不能视为完成 */
    STREAM_TRUNCATED
}

/** 单轮活动统计，由工具执行层回填。 */
data class TurnActivity(
    val toolCallCount: Int = 0,
    val successfulMutationCount: Int = 0,
    val verificationCount: Int = 0,
    val verificationPassed: Boolean = false
) {
    fun plus(other: TurnActivity) = TurnActivity(
        toolCallCount = toolCallCount + other.toolCallCount,
        successfulMutationCount = successfulMutationCount + other.successfulMutationCount,
        verificationCount = verificationCount + other.verificationCount,
        verificationPassed = verificationPassed || other.verificationPassed
    )
}

/**
 * 完成判定门禁（执行型门禁）。
 *
 * 只在用户请求属于执行/修改/修复类时生效；纯对话或问答轮直接放行，
 * 避免把正常一问一答误判成「未完成」。
 */
object CompletionGate {

    private val EXECUTION_REQUEST = Regex(
        "(修复|修改|改成|改为|实现|新增|添加|删除|移除|重构|优化|部署|安装|构建|编译|跑测试|运行测试|执行|创建|生成|更新|接入|迁移|升级|替换|配置)",
        RegexOption.IGNORE_CASE
    )

    private val COMPLETION_DECLARATION = Regex(
        "(已经完成|已完成|任务完成|全部完成|已修复|修复完成|已解决|已实现|已接入|已完成修复|done|completed|fixed|finished)",
        RegexOption.IGNORE_CASE
    )

    private val MUTATION_TOOL = Regex(
        "(write|edit|create|delete|remove|move|copy|rename|patch|install|deploy)",
        RegexOption.IGNORE_CASE
    )

    private val VERIFICATION_COMMAND = Regex(
        "(gradlew|gradle|pytest|npm\\s+(run\\s+)?test|npm\\s+run\\s+build|mvn|ctest|testDebugUnitTest|"
            + "\\btest\\b|\\bbuild\\b|\\bcheck\\b|\\blint\\b|assemble|compile)",
        RegexOption.IGNORE_CASE
    )

    fun isExecutionRequest(text: String): Boolean = EXECUTION_REQUEST.containsMatchIn(text)

    fun declaresCompletion(text: String): Boolean = COMPLETION_DECLARATION.containsMatchIn(text)

    fun isMutationTool(toolName: String): Boolean = MUTATION_TOOL.containsMatchIn(toolName)

    /** 验证类工具：shell 命令命中测试/构建/检查关键词，或工具名本身是 test/verify/check */
    fun isVerificationTool(toolName: String, argumentsText: String): Boolean {
        val normalized = toolName.lowercase()
        if (normalized.contains("test") || normalized.contains("verify") || normalized.contains("check")) return true
        if (!normalized.contains("shell") && !normalized.contains("command") && !normalized.contains("exec")) return false
        return argumentsText.isNotEmpty() && VERIFICATION_COMMAND.containsMatchIn(argumentsText)
    }

    fun needsFollowUp(verdict: CompletionVerdict): Boolean =
        verdict == CompletionVerdict.UNVERIFIED || verdict == CompletionVerdict.NARRATION_ONLY

    fun followUpHint(verdict: CompletionVerdict): String = when (verdict) {
        CompletionVerdict.NARRATION_ONLY ->
            "上一轮没有执行任何工具动作，不能直接声称完成。请先落实实际修改，再运行一次验证命令（测试/构建/检查）。"
        CompletionVerdict.UNVERIFIED ->
            "本轮已有变更但还没有验证证据。请运行一次验证命令（测试/构建/检查），确认通过后再声明完成。"
        else -> ""
    }

    fun notice(verdict: CompletionVerdict): String = when (verdict) {
        CompletionVerdict.UNVERIFIED -> "\n\n⚠️ 未验证完成：本轮有变更但缺少验证证据。"
        CompletionVerdict.NARRATION_ONLY -> "\n\n⚠️ 未验证完成：本轮没有实际执行工具动作。"
        CompletionVerdict.STEPS_EXHAUSTED -> "\n\n⚠️ 迭代轮次已耗尽，任务未完成。"
        CompletionVerdict.STREAM_TRUNCATED -> "\n\n⚠️ 回复被截断，任务未完成。"
        CompletionVerdict.COMPLETED -> ""
    }

    /**
     * 计算本轮完成结论。
     *
     * - 纯对话/问答轮 → COMPLETED（门禁不介入）
     * - 执行轮无任何工具动作 → NARRATION_ONLY（提问式回复不拦）
     * - 执行轮有变更但无通过的验证 → UNVERIFIED
     * - 步数耗尽/流截断 → 对应独立状态
     */
    fun evaluate(
        userRequest: String,
        reply: String,
        activity: TurnActivity,
        stepsExhausted: Boolean = false,
        streamTruncated: Boolean = false
    ): CompletionVerdict {
        if (streamTruncated) return CompletionVerdict.STREAM_TRUNCATED
        if (stepsExhausted) return CompletionVerdict.STEPS_EXHAUSTED
        if (!isExecutionRequest(userRequest)) return CompletionVerdict.COMPLETED

        if (activity.toolCallCount == 0) {
            val askingBack = reply.trimEnd().let { it.endsWith("?") || it.endsWith("？") }
            return if (!askingBack) CompletionVerdict.NARRATION_ONLY else CompletionVerdict.COMPLETED
        }

        val hasMutation = activity.successfulMutationCount > 0
        val hasVerification = activity.verificationCount > 0
        if ((hasMutation || hasVerification) && !activity.verificationPassed) {
            return CompletionVerdict.UNVERIFIED
        }
        return CompletionVerdict.COMPLETED
    }
}

/** 由单个工具结果归类出的本轮活动增量。 */
fun classifyToolActivity(
    toolName: String,
    argumentsText: String,
    success: Boolean
): TurnActivity {
    val verification = CompletionGate.isVerificationTool(toolName, argumentsText)
    return TurnActivity(
        toolCallCount = 1,
        successfulMutationCount = if (success && CompletionGate.isMutationTool(toolName)) 1 else 0,
        verificationCount = if (verification) 1 else 0,
        verificationPassed = success && verification
    )
}
