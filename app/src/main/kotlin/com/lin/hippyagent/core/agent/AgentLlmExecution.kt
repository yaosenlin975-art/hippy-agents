package com.lin.hippyagent.core.agent

import com.lin.hippyagent.core.agent.session.SessionMessage
import com.lin.hippyagent.core.context.ContextCompactionStuckException
import com.lin.hippyagent.core.context.ContextOverflowRecovery
import com.lin.hippyagent.core.memory.compaction.IterativeSummaryMerger
import com.lin.hippyagent.core.model.AuthProfileManager
import com.lin.hippyagent.core.model.FailoverAction
import com.lin.hippyagent.core.model.FailoverDecision
import com.lin.hippyagent.core.model.FailoverEngine
import com.lin.hippyagent.core.model.FailoverError
import com.lin.hippyagent.core.model.FailoverReason
import com.lin.hippyagent.core.model.LlmRateLimitException
import com.lin.hippyagent.core.model.ModelCallRequest
import com.lin.hippyagent.core.model.ModelCallResponse
import com.lin.hippyagent.core.model.ModelClient
import com.lin.hippyagent.core.model.ModelMessage
import com.lin.hippyagent.core.model.routing.AuthErrorClassifier
import com.lin.hippyagent.core.trace.SpanCollector
import com.lin.hippyagent.core.trace.SpanContext
import com.lin.hippyagent.core.trace.SpanType
import com.lin.hippyagent.core.trace.TraceContextElement
import kotlin.coroutines.coroutineContext
import kotlin.math.min
import kotlin.math.pow
import kotlin.random.Random
import kotlinx.coroutines.delay
import timber.log.Timber

internal data class RoutedModelResult(val modelName: String, val client: ModelClient)

/**
     * 调用 LLM 执行真正的上下文压缩。
     * 如果调用失败，回退到规则摘要（IterativeSummaryMerger）。
     */
internal suspend fun Agent.performLlmCompaction(
        compactionPrompt: String,
        existingSummary: String?,
        messagesToCompress: List<com.lin.hippyagent.core.agent.session.SessionMessage>
    ): String {
        val traceCtx = coroutineContext[TraceContextElement]
        val span = if (traceCtx != null) {
            SpanCollector.startSpan(
                type = SpanType.CONTEXT_COMPACTION,
                traceId = traceCtx.traceId,
                parentSpanId = traceCtx.parentSpanId,
                props = mapOf(
                    "beforeTokens" to messagesToCompress.sumOf { it.content.toByteArray(Charsets.UTF_8).size / 4 },
                    "strategy" to "summarize"
                )
            )
        } else {
            SpanContext.NoOp
        }
        try {
            val result = try {
                // B4：摘要优先用 summaryModel（端侧），失败降级到主模型
                val summaryModelName = profile.summaryModelName.takeIf { it.isNotEmpty() }
                    ?: profile.modelName
                val summaryModelProvider = profile.summaryModelProvider.takeIf { it.isNotEmpty() }
                    ?: profile.modelProvider

                val request = ModelCallRequest(
                    model = stripModelPrefix(summaryModelName),
                    messages = listOf(
                        ModelMessage(role = "system", content = Agent.COMPACT_SYSTEM_PROMPT),
                        ModelMessage(role = "user", content = compactionPrompt)
                    ),
                    temperature = 0.3f,
                    maxTokens = 2048
                )

                // B4：若 summaryModelProvider 是端侧，先确保引擎加载
                if (summaryModelProvider.startsWith("ondevice-")) {
                    onDeviceModelManager?.ensureEngineLoaded(summaryModelName)
                }
                val summaryClient = resolveModelClient(summaryModelProvider)

                val resp = try {
                    callLlmWithRetryAndRateLimit(request, summaryClient)
                } catch (e: Exception) {
                    // B4：summaryModel 失败，降级到主模型
                    if (summaryModelName != profile.modelName || summaryModelProvider != profile.modelProvider) {
                        Timber.w(e, "Summary model failed, falling back to primary model")
                        callLlmWithRetryAndRateLimit(
                            request.copy(model = stripModelPrefix(profile.modelName)),
                            modelClient
                        )
                    } else {
                        throw e
                    }
                }
                val summary = resp.choices.firstOrNull()?.message?.content
                    ?: throw IllegalStateException("Compression LLM returned no content")

                if (existingSummary != null) {
                    summaryMerger.mergeWithNewSummary(existingSummary, summary)
                } else {
                    summary
                }
            } catch (e: Exception) {
                Timber.w(e, "LLM compaction failed, falling back to rule-based summary")
                var summary = if (existingSummary != null) {
                    summaryMerger.merge(existingSummary, messagesToCompress)
                } else {
                    summaryMerger.merge("", messagesToCompress)
                }

                val fallbackConfig = profile.running.lightContextConfig.contextCompactConfig
                if (fallbackConfig.compactionFallbackEnabled) {
                    val contextWindow = resolveModelContextWindow() ?: profile.running.maxInputLength
                    val summaryTokens = summary.toByteArray(Charsets.UTF_8).size / 4
                    val maxSummaryTokens = (contextWindow * (1f - fallbackConfig.compactionFallbackReserveRatio)).toInt()

                    if (summaryTokens > maxSummaryTokens) {
                        Timber.w("Rule-based summary still over limit ($summaryTokens > $maxSummaryTokens), re-splitting with fallback ratio ${fallbackConfig.compactionFallbackReserveRatio}")
                        val fallbackReserve = (contextWindow * fallbackConfig.compactionFallbackReserveRatio).toInt()
                        var keepCount = 0
                        var keepTokens = 0
                        for (i in messagesToCompress.indices.reversed()) {
                            val msgTokens = messagesToCompress[i].content.toByteArray(Charsets.UTF_8).size / 4 + 4
                            if (keepTokens + msgTokens > fallbackReserve) break
                            keepCount++
                            keepTokens += msgTokens
                        }
                        if (keepCount < messagesToCompress.size) {
                            val toCompress = messagesToCompress.dropLast(keepCount)
                            summary = if (existingSummary != null) {
                                summaryMerger.merge(existingSummary, toCompress)
                            } else {
                                summaryMerger.merge("", toCompress)
                            }
                            Timber.w("Fallback re-split: compressed ${toCompress.size} messages, promoted $keepCount recent messages")
                        }
                    }
                }

                summary
            }
            SpanCollector.end(span, extraProps = mapOf(
                "afterTokens" to (result.toByteArray(Charsets.UTF_8).size / 4)
            ))
            return result
        } catch (e: Exception) {
            SpanCollector.end(span, error = e.message)
            throw e
        }
    }

internal suspend fun Agent.resolveRoutedModel(
        sessionId: String,
        content: String,
        overrideModel: String?,
        escalatedThisTurn: Boolean,
        effectiveClient: ModelClient,
        isStream: Boolean = false,
        hasTools: Boolean = false
    ): RoutedModelResult {
        val tag = if (isStream) "(stream)" else ""
        val routedModel = if (overrideModel == null && modelRouter != null) {
            if (escalatedThisTurn && profile.complexModelName.isNotEmpty()) {
                Timber.d("ModelRouter$tag: ESCALATED → using HEAVY model ${profile.complexModelName}")
                stripModelPrefix(profile.complexModelName)
            } else {
                val historyTokens = tokenUsageState.value.totalTokens.toInt()
                val sessionSt = _state.value.getSessionState(sessionId)
                val routingConfig = com.lin.hippyagent.core.model.routing.RoutingConfig(
                    lightModel = profile.modelName,
                    heavyModel = if (profile.complexModelName.isNotEmpty()) profile.complexModelName else profile.modelName,
                    onDeviceModel = profile.fallbackModelName.takeIf {
                        it.isNotEmpty() && profile.fallbackModelProvider.startsWith("ondevice-")
                    }
                )
                val routing = modelRouter.selectModelWithOnDevice(
                    message = content,
                    config = routingConfig,
                    toolCallCount = sessionSt.toolCallCount,
                    historyTokenEstimate = historyTokens,
                    hasTools = hasTools
                )
                if (routing.usedLightModel) {
                    Timber.d("ModelRouter$tag: using LIGHT model ${routing.selectedModel} (score=${routing.score})")
                } else {
                    Timber.d("ModelRouter$tag: using HEAVY model ${routing.selectedModel} (score=${routing.score})")
                }
                stripModelPrefix(routing.selectedModel)
            }
        } else {
            stripModelPrefix(overrideModel ?: profile.modelName)
        }

        var routingClient = effectiveClient
        if (overrideModel == null && modelRouter != null && profile.complexModelName.isNotEmpty()
            && routedModel == stripModelPrefix(profile.complexModelName)
            && profile.complexModelProvider.isNotEmpty()
        ) {
            val complexClient = resolveModelClient(profile.complexModelProvider)
            if (complexClient !== effectiveClient) {
                Timber.d("ModelRouter$tag: switching client to complexModelProvider=${profile.complexModelProvider}")
                routingClient = complexClient
            }
        } else if (overrideModel == null && modelRouter != null
            && profile.fallbackModelProvider.startsWith("ondevice-")
            && profile.fallbackModelName.isNotEmpty()
            && routedModel == stripModelPrefix(profile.fallbackModelName)
        ) {
            val onDeviceClient = resolveModelClient(profile.fallbackModelProvider)
            if (onDeviceClient !== effectiveClient) {
                Timber.d("ModelRouter$tag: switching client to onDevice provider=${profile.fallbackModelProvider}")
                routingClient = onDeviceClient
            }
        }

        return RoutedModelResult(routedModel, routingClient)
    }

internal fun Agent.shouldAutoContinue(
        content: String?,
        autoContinueExtraCount: Int
    ): Boolean {
        return profile.running.autoContinueOnTextOnly && !content.isNullOrBlank() && autoContinueExtraCount < AUTO_CONTINUE_MAX_EXTRA
    }

internal fun Agent.autoContinueSystemHint(): String {
        val lang = profile.running.agentLanguage.trim().lowercase()
        return if (lang == "zh") AUTO_CONTINUE_HINT_ZH else AUTO_CONTINUE_HINT_EN
    }

internal fun Agent.autoContinueTailContext(text: String): String {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return ""
        if (trimmed.length <= AUTO_CONTINUE_TAIL_CHARS) return trimmed
        return trimmed.takeLast(AUTO_CONTINUE_TAIL_CHARS).trimStart()
    }

internal suspend fun Agent.callLlmWithRetryAndRateLimit(request: ModelCallRequest, client: ModelClient = modelClient): ModelCallResponse {
        val cfg = profile.running
        if (!cfg.llmRetryEnabled) {
            return rateLimiter.acquireAndExecute { client.chatCompletion(request) }
        }

        // P0-3: 如果 FailoverEngine 可用，走故障转移流程
        if (failoverEngine != null) {
            return executeWithFailover(request, client)
        }

        // 原始简单重试逻辑（作为后备）
        var lastException: Throwable? = null
        for (attempt in 0..cfg.llmRetryMaxRetries) {
            try {
                return rateLimiter.acquireAndExecute { client.chatCompletion(request) }
            } catch (e: LlmRateLimitException) {
                throw e
            } catch (e: Exception) {
                lastException = e
                if (e.message?.contains("401") == true || e.message?.contains("403") == true) {
                    throw e
                }
                if (e.message?.contains("429") == true) {
                    rateLimiter.notify429()
                    continue
                }
                if (attempt < cfg.llmRetryMaxRetries) {
                    val baseMs = (cfg.llmRetryBackoffBase * 1000).toLong()
                    val capMs = (cfg.llmRetryBackoffCap * 1000).toLong()
                    val delayMs = min(
                        (baseMs * 2.0.pow(attempt.toDouble())).toLong(),
                        capMs
                    )
                    val jitter = if (delayMs > 100) Random.nextLong(0, delayMs / 4) else 0
                    Timber.w("LLM call failed (attempt ${attempt + 1}/${cfg.llmRetryMaxRetries}), retrying in ${delayMs + jitter}ms: ${e.message}")
                    delay(delayMs + jitter)
                }
            }
        }
        // 主模型重试耗尽，尝试 profile 配置的 fallback 模型
        if (profile.fallbackModelName.isNotEmpty()) {
            Timber.w("Primary model exhausted (simple retry), trying fallback: ${profile.fallbackModelName}")
            val fallbackClient = resolveModelClient(
                profile.fallbackModelProvider.takeIf { it.isNotEmpty() && it != profile.modelProvider }
            )
            try {
                val result = rateLimiter.acquireAndExecute { fallbackClient.chatCompletion(request.copy(model = stripModelPrefix(profile.fallbackModelName))) }
                // 标记当前会话使用了 fallback 模型
                currentSessionId()?.let { sid ->
                    updateSessionState(sid) { it.copy(usedFallbackModel = profile.fallbackModelName) }
                }
                return result
            } catch (e: Exception) {
                Timber.e(e, "Fallback model also failed (simple retry): ${profile.fallbackModelName}")
            }
        }
        throw lastException ?: RuntimeException("All model retries exhausted")
    }

/**
     * P0-3: 使用 FailoverEngine 执行 LLM 调用，支持 Profile 轮换和智能重试。
     */
internal suspend fun Agent.executeWithFailover(request: ModelCallRequest, client: ModelClient = modelClient): ModelCallResponse {
        var currentRequest = request
        var retryCount = 0
        var lastFailure: Throwable? = null
        val maxRetries = profile.running.llmRetryMaxRetries

        while (retryCount <= maxRetries) {
            try {
                val result = rateLimiter.acquireAndExecute { client.chatCompletion(currentRequest) }
                failoverEngine?.resetRetryCount()
                return result
            } catch (e: LlmRateLimitException) {
                throw e // 由 rateLimiter 自行处理
            } catch (e: Exception) {
                val engine = failoverEngine ?: throw e
                val failoverError = engine.classifyError(e)
                val decision = decideFailoverWithRetry(engine, failoverError, retryCount)

                Timber.w("Failover: ${decision.action} - ${decision.reason}")

                when (decision.action) {
                    // 放弃/上交用户时补一条可操作提示，避免用户只看到原始 401/oauth 文本
                    FailoverAction.GIVE_UP -> throw failoverError.withUserHint()
                    FailoverAction.SURFACE_TO_USER -> throw failoverError.withUserHint()
                    FailoverAction.COMPRESS_CONTEXT -> {
                        // 反应式恢复：压缩 → 重建消息 → 有限次重试；压缩后仍超预算走机械截断/ stuck
                        val recovered = try {
                            recoverFromContextOverflow(currentRequest, client)
                        } catch (e: LlmRateLimitException) {
                            throw e
                        } catch (e: ContextCompactionStuckException) {
                            throw e
                        } catch (e: Exception) {
                            Timber.w(e, "Reactive context compaction failed")
                            lastFailure = e
                            null
                        }
                        if (recovered != null) {
                            failoverEngine?.resetRetryCount()
                            return recovered
                        }
                        retryCount++
                    }
                    FailoverAction.ROTATE_PROFILE -> {
                        if (decision.retryDelayMs > 0) delay(decision.retryDelayMs)
                        // Profile 轮换由 ModelClient 层面处理（通过 AuthProfileManager 的 cooldown）
                        retryCount++
                    }
                    FailoverAction.SWITCH_MODEL -> {
                        if (decision.nextModel != null) {
                            currentRequest = currentRequest.copy(model = stripModelPrefix(decision.nextModel))
                        }
                        if (decision.retryDelayMs > 0) delay(decision.retryDelayMs)
                        retryCount++
                    }
                    FailoverAction.SWITCH_PROVIDER -> {
                        // Provider 切换需要重建 ModelClient，当前暂由外层处理
                        if (decision.retryDelayMs > 0) delay(decision.retryDelayMs)
                        retryCount++
                    }
                    FailoverAction.RETRY_SAME -> {
                        if (decision.retryDelayMs > 0) delay(decision.retryDelayMs)
                        retryCount++
                    }
                }
            }
        }

        // 主模型重试耗尽，尝试 profile 配置的 fallback 模型
        if (profile.fallbackModelName.isNotEmpty()) {
            Timber.w("Primary model exhausted, trying fallback: ${profile.fallbackModelName}")
            val fallbackClient = resolveModelClient(
                profile.fallbackModelProvider.takeIf { it.isNotEmpty() && it != profile.modelProvider }
            )
            val fallbackRequest = currentRequest.copy(model = stripModelPrefix(profile.fallbackModelName))
            try {
                val result = rateLimiter.acquireAndExecute { fallbackClient.chatCompletion(fallbackRequest) }
                failoverEngine?.resetRetryCount()
                // 标记当前会话使用了 fallback 模型
                currentSessionId()?.let { sid ->
                    updateSessionState(sid) { it.copy(usedFallbackModel = profile.fallbackModelName) }
                }
                return result
            } catch (e: Exception) {
                Timber.e(e, "Fallback model also failed: ${profile.fallbackModelName}")
            }
        }

        throw lastFailure ?: FailoverError("达到最大重试次数", com.lin.hippyagent.core.model.FailoverReason.UNKNOWN)
    }

/**
     * 上下文溢出的反应式恢复：按 RunningConfig 的阈值与次数上限，压缩后重新估算并重试。
     *
     * 压缩走 [buildPrompt] 的既有链路（含配对保护与摘要持久化）；压缩 LLM 失败时
     * [performLlmCompaction] 内部已退化到规则摘要，外层再兜一层机械截断。
     * 重入时直接放弃，避免压缩调用自身再溢出导致递归。
     */
internal suspend fun Agent.recoverFromContextOverflow(
        request: ModelCallRequest,
        client: ModelClient = modelClient
    ): ModelCallResponse {
        val sessionId = currentSessionId()
            ?: throw FailoverError("上下文过长但无当前会话，无法压缩", FailoverReason.CONTEXT_TOO_LONG)
        if (!contextOverflowRecoveryInFlight.compareAndSet(false, true)) {
            throw FailoverError("压缩恢复已在执行中，跳过重入", FailoverReason.CONTEXT_TOO_LONG)
        }
        try {
            val running = profile.running
            val compactConfig = running.lightContextConfig.contextCompactConfig
            val modelWindow = resolveModelContextWindow() ?: running.maxInputLength
            val budgetTokens = (modelWindow * compactConfig.compactThresholdRatio).toInt()

            val recovery = ContextOverflowRecovery(
                maxAttempts = compactConfig.compactionRetryMaxAttempts,
                stuckStrikes = compactConfig.compactionStuckStrikes,
                backoffBaseMs = (running.llmRetryBackoffBase * 1000).toLong(),
                backoffCapMs = (running.llmRetryBackoffCap * 1000).toLong(),
                estimateTokens = { contextManager.estimateModelMessages(it) },
                compact = {
                    if (!contextManager.useCompression) null else buildPrompt(sessionId).messages
                },
                truncate = { messages, budget ->
                    contextManager.shrinkModelMessagesToBudget(messages, budget)
                }
            )

            return recovery.recover(
                messages = request.messages,
                budgetTokens = budgetTokens,
                maxTokens = modelWindow,
                isContextOverflow = { error ->
                    failoverEngine?.classifyError(error)?.reason == FailoverReason.CONTEXT_TOO_LONG
                },
                call = { newMessages ->
                    rateLimiter.acquireAndExecute {
                        client.chatCompletion(request.copy(messages = newMessages))
                    }
                }
            )
        } finally {
            contextOverflowRecoveryInFlight.set(false)
        }
    }

internal val AUTO_CONTINUE_MAX_EXTRA = 2

internal val AUTO_CONTINUE_TAIL_CHARS = 600

internal val AUTO_CONTINUE_HINT_ZH = """
<system-hint>你上一轮的回复只包含纯文本，没有使用任何工具。
请根据<previous-assistant-tail>中的结尾内容（若有）在本轮推理中判断：仍需执行则立刻 tool；已完结则简短收尾。
需要操作时勿只输出计划或代码块。</system-hint>
""".trimIndent()

internal val AUTO_CONTINUE_HINT_EN = """
<system-hint>Your previous assistant turn had text only (no tool calls).
Use the trailing excerpt in <previous-assistant-tail> (if present) plus the conversation to decide in this **reasoning** step: if the user's task still needs tools, emit tool_use now; if it is fully done, reply with a short text only (no tools).
Do not stop with plans or code fences alone when tools are still needed.</system-hint>
""".trimIndent()

/**
 * 把本次真实重试次数交给 FailoverEngine。之前固定传 0，导致 maxRetries 永不触发、
 * GIVE_UP 分支不可达，熔断/放弃策略形同虚设。
 */
internal fun decideFailoverWithRetry(
    engine: FailoverEngine,
    error: FailoverError,
    retryCount: Int
): FailoverDecision = engine.decide(error, currentRetry = retryCount)

/**
 * 给最终抛给用户的失败补一条可操作提示（登录过期 / 凭据无效 / 限流 / 网络）。
 * 分类不到时原样返回，不改变既有错误文本与类型。
 */
internal fun FailoverError.withUserHint(): FailoverError {
    val hint = AuthErrorClassifier.classify(message) ?: return this
    Timber.w("Failover hint: %s - %s", hint.kind, hint.message)
    return FailoverError(
        message = "${message.orEmpty()}\n提示：${hint.message}",
        reason = reason,
        provider = provider,
        model = model,
        profileId = profileId,
        httpStatus = httpStatus,
        code = code,
        rawError = rawError,
        cause = cause ?: this
    )
}
