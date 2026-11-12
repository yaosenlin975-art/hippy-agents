package com.lin.hippyagent.core.model.routing

/**
 * 把 LLM 调用失败原文归类成用户可操作的提示。
 *
 * 只认明确子串，宁缺勿滥：匹配不到就返回 null，让原始错误自己暴露。
 */
object AuthErrorClassifier {

    enum class Kind {
        LOGIN_EXPIRED,
        INVALID_CREDENTIALS,
        RATE_LIMITED,
        NETWORK
    }

    data class Hint(val kind: Kind, val message: String)

    private data class Rule(
        val kind: Kind,
        val keywords: List<String>,
        val message: String
    )

    // 顺序即优先级：登录过期要先于泛化的 401 判定
    private val rules = listOf(
        Rule(
            Kind.LOGIN_EXPIRED,
            listOf(
                "token expired", "expired_token", "refresh token", "invalid_grant",
                "session expired", "login required"
            ),
            "登录状态已过期：请到「设置 → 账号」重新登录该 Provider 后重试"
        ),
        Rule(
            Kind.INVALID_CREDENTIALS,
            listOf(
                "invalid api key", "invalid_api_key", "unauthorized", "authentication failed",
                "invalid credentials", "access denied", "401", "403"
            ),
            "凭据无效或无权限：请检查 API Key / OAuth 授权，必要时重新授权"
        ),
        Rule(
            Kind.RATE_LIMITED,
            listOf("rate limit", "too many requests", "429", "quota exceeded"),
            "触发限流或额度用尽：请稍后重试，或在设置中切换其他 Provider / Profile"
        ),
        Rule(
            Kind.NETWORK,
            listOf("timeout", "timed out", "connection refused", "unknown host", "connect exception"),
            "网络不可达：请检查网络或代理设置后重试"
        )
    )

    fun classify(rawMessage: String?): Hint? {
        val message = rawMessage?.lowercase()?.takeIf { it.isNotBlank() } ?: return null
        val rule = rules.firstOrNull { rule -> rule.keywords.any { message.contains(it) } } ?: return null
        return Hint(rule.kind, rule.message)
    }
}
