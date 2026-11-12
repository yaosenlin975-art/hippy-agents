package com.lin.hippyagent.core.accessibility

import com.lin.hippyagent.core.security.PatternLibrary

/**
 * 审计日志脱敏：把 PII 单向替换为类型占位符。
 *
 * 与 [com.lin.hippyagent.core.security.pii.PiiMasker] 的区别：审计日志不需要还原，
 * 因此不维护 token 映射表，避免敏感原文在内存里留存第二份。
 *
 * 规则顺序：身份证/银行卡先于手机号，避免长数字串被 11 位手机号规则截断。
 */
object AuditLogSanitizer {

    /** 单字段最大保留长度，超出截断，避免把整段输入框文本写进 logcat。 */
    const val MAX_FIELD_LENGTH = 200

    fun sanitize(input: String?): String? {
        if (input.isNullOrEmpty()) return input
        var result = input
        result = PatternLibrary.IDCARD_CN.replace(result, "[IDCARD]")
        result = PatternLibrary.BANKCARD.replace(result, "[BANKCARD]")
        result = PatternLibrary.PHONE_CN.replace(result, "[PHONE]")
        result = PatternLibrary.EMAIL.replace(result, "[EMAIL]")
        return if (result.length > MAX_FIELD_LENGTH) {
            result.take(MAX_FIELD_LENGTH) + "…"
        } else {
            result
        }
    }
}
