package com.lin.hippyagent.core.context

import com.lin.hippyagent.core.agent.session.SessionMessage
import kotlin.math.roundToInt

/**
 * 基于字节的轻量级 Token 估算器
 * 参考 QwenPaw 的 EstimatedTokenCounter 实现
 */
class TokenEstimator(
    private val estimateDivisor: Float = 4.0f
) {
    /**
     * 估算文本的 token 数量。
     *
     * 字节估算（utf8_bytes / divisor）对 ASCII 足够，但中文/emoji 每字符 2-3 字节
     * 只估出 0.5-0.75 token，明显低于真实 tokenizer（1 字约 1.5-2 token），
     * 导致压缩触发滞后。这里以 rune（码点）数作为下限兜底。
     */
    fun count(text: String): Int {
        if (text.isEmpty()) return 0
        val byteEstimate = (text.toByteArray(Charsets.UTF_8).size / estimateDivisor).roundToInt()
        return maxOf(byteEstimate, runeLowerBound(text, estimateDivisor))
    }

    /**
     * 码点口径下限：非 ASCII 码点按 1 token 计（CJK/emoji 常被字节估算低估），
     * ASCII 仍按字节/divisor。纯 ASCII 文本结果与旧实现完全一致。
     */
    private fun runeLowerBound(text: String, divisor: Float): Int {
        var ascii = 0
        var nonAscii = 0
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            if (cp < 0x80) ascii++ else nonAscii++
            i += Character.charCount(cp)
        }
        return (nonAscii + ascii / divisor).roundToInt()
    }

    /**
     * 估算消息列表的总 token 数量
     */
    fun countMessages(messages: List<SessionMessage>): Int {
        return messages.sumOf { countMessage(it) }
    }

    /**
     * 估算单条消息的 token 数量
     */
    fun countMessage(message: SessionMessage): Int {
        var tokens = count(message.content)
        // role 标记约占 4 tokens
        tokens += 4
        // tool calls 额外开销
        if (message.toolCalls.isNotEmpty()) {
            tokens += message.toolCalls.sumOf { tc ->
                count(tc.name) + count(tc.arguments) + (tc.output?.let { count(it) } ?: 0) + 10
            }
        }
        return tokens
    }
}

