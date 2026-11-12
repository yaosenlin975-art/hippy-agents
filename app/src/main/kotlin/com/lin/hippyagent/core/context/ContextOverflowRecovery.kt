package com.lin.hippyagent.core.context

import com.lin.hippyagent.core.model.ModelCallResponse
import com.lin.hippyagent.core.model.ModelMessage
import kotlin.math.min
import kotlin.math.pow
import kotlinx.coroutines.delay
import timber.log.Timber

/**
 * 压缩后仍然超出预算、且无法继续降级时抛出。
 *
 * 与普通重试失败区分：调用方可以据此停止继续压缩/重发，直接向用户或上层给出可诊断原因。
 */
class ContextCompactionStuckException(
    val usageRatio: Float,
    val thresholdTokens: Int,
    val compactionAttempts: Int,
    val maxTokens: Int
) : RuntimeException(
    "上下文压缩后仍超出预算：ratio=${"%.2f".format(usageRatio)}, " +
        "threshold=$thresholdTokens, attempts=$compactionAttempts, maxTokens=$maxTokens"
)

/**
 * 上下文溢出（CONTEXT_TOO_LONG）的反应式恢复。
 *
 * 顺序：压缩 → 重新估算 → 仍未超预算才重发；压缩后仍超预算时先机械截断，
 * 仍放不下则不发原样请求、继续下一次压缩，连续 [stuckStrikes] 次仍超预算即判定 stuck。
 * 所有重试都有次数上限与指数退避，杜绝压缩失败后的无限重试。
 *
 * 纯 Kotlin，无 Android 依赖，便于用假客户端直接验证。
 */
internal class ContextOverflowRecovery(
    private val maxAttempts: Int,
    private val stuckStrikes: Int,
    private val backoffBaseMs: Long,
    private val backoffCapMs: Long,
    private val estimateTokens: (List<ModelMessage>) -> Int,
    /** 压缩并重建消息；返回 null 表示压缩不可用，直接走机械截断 */
    private val compact: suspend () -> List<ModelMessage>?,
    private val truncate: (List<ModelMessage>, Int) -> List<ModelMessage>
) {

    suspend fun recover(
        messages: List<ModelMessage>,
        budgetTokens: Int,
        maxTokens: Int,
        isContextOverflow: (Throwable) -> Boolean,
        call: suspend (List<ModelMessage>) -> ModelCallResponse
    ): ModelCallResponse {
        val effectiveBudget = budgetTokens.coerceAtLeast(1)
        val attemptsLimit = maxAttempts.coerceAtLeast(1)
        val strikesLimit = stuckStrikes.coerceAtLeast(1)
        var current = messages
        var attempts = 0
        var strikes = 0

        while (attempts < attemptsLimit) {
            if (attempts > 0) delay(backoffMs(attempts))
            attempts++

            current = try {
                compact() ?: truncate(current, effectiveBudget)
            } catch (e: Exception) {
                // 压缩 LLM 失败/超时：退化为机械截断，不再重试压缩本身
                Timber.w(e, "Context compaction failed, falling back to mechanical truncation")
                truncate(current, effectiveBudget)
            }

            val tokens = estimateTokens(current)
            if (tokens > effectiveBudget) {
                strikes++
                current = truncate(current, effectiveBudget)
                val afterTrim = estimateTokens(current)
                Timber.w(
                    "Compaction attempt $attempts still over budget: " +
                        "${if (afterTrim == tokens) tokens else "$tokens→$afterTrim"} > $effectiveBudget " +
                        "(strike $strikes/$strikesLimit)"
                )
                if (strikes >= strikesLimit) {
                    throw stuck(afterTrim, effectiveBudget, maxTokens, attempts)
                }
                if (afterTrim > effectiveBudget) {
                    // 降级后仍放不下：不发原样请求，进入下一次压缩尝试
                    continue
                }
            }

            try {
                return call(current)
            } catch (e: Exception) {
                if (!isContextOverflow(e)) throw e
                Timber.w(e, "Still context too long after compaction attempt $attempts")
            }
        }

        throw stuck(estimateTokens(current), effectiveBudget, maxTokens, attempts)
    }

    private fun backoffMs(attempt: Int): Long {
        if (backoffBaseMs <= 0L) return 0L
        val exponential = (backoffBaseMs * 2.0.pow(attempt - 1)).toLong()
        return min(exponential, backoffCapMs.coerceAtLeast(backoffBaseMs))
    }

    private fun stuck(
        tokens: Int,
        budgetTokens: Int,
        maxTokens: Int,
        attempts: Int
    ) = ContextCompactionStuckException(
        usageRatio = tokens.toFloat() / maxTokens.coerceAtLeast(1),
        thresholdTokens = budgetTokens,
        compactionAttempts = attempts,
        maxTokens = maxTokens
    )
}
