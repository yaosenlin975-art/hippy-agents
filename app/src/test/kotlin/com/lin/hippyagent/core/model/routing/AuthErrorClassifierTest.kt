package com.lin.hippyagent.core.model.routing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthErrorClassifierTest {

    @Test
    fun `invalid grant maps to login expired`() {
        val hint = AuthErrorClassifier.classify("oauth error: invalid_grant")
        assertEquals(AuthErrorClassifier.Kind.LOGIN_EXPIRED, hint?.kind)
        assertTrue(hint!!.message.contains("重新登录"))
    }

    @Test
    fun `expired token maps to login expired`() {
        assertEquals(
            AuthErrorClassifier.Kind.LOGIN_EXPIRED,
            AuthErrorClassifier.classify("401 token expired, please re-auth")?.kind
        )
    }

    @Test
    fun `login expired takes precedence over generic 401`() {
        assertEquals(
            AuthErrorClassifier.Kind.LOGIN_EXPIRED,
            AuthErrorClassifier.classify("401 expired_token")?.kind
        )
    }

    @Test
    fun `plain 401 maps to invalid credentials`() {
        val hint = AuthErrorClassifier.classify("401 Unauthorized")
        assertEquals(AuthErrorClassifier.Kind.INVALID_CREDENTIALS, hint?.kind)
        assertTrue(hint!!.message.contains("API Key"))
    }

    @Test
    fun `invalid api key maps to invalid credentials`() {
        assertEquals(
            AuthErrorClassifier.Kind.INVALID_CREDENTIALS,
            AuthErrorClassifier.classify("Invalid API key provided")?.kind
        )
    }

    @Test
    fun `429 maps to rate limited`() {
        assertEquals(
            AuthErrorClassifier.Kind.RATE_LIMITED,
            AuthErrorClassifier.classify("429 Too Many Requests")?.kind
        )
    }

    @Test
    fun `connection refused maps to network`() {
        assertEquals(
            AuthErrorClassifier.Kind.NETWORK,
            AuthErrorClassifier.classify("java.net.ConnectException: Connection refused")?.kind
        )
    }

    @Test
    fun `unrelated text is not misclassified`() {
        assertNull(AuthErrorClassifier.classify("model returned malformed json"))
        assertNull(AuthErrorClassifier.classify(""))
        assertNull(AuthErrorClassifier.classify(null))
    }
}
