package com.lin.hippyagent.core.agent

import com.lin.hippyagent.core.model.FailoverAction
import com.lin.hippyagent.core.model.FailoverConfig
import com.lin.hippyagent.core.model.FailoverEngine
import com.lin.hippyagent.core.model.FailoverError
import com.lin.hippyagent.core.model.FailoverReason
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * M5：executeWithFailover 之前固定传 currentRetry = 0，导致 maxRetries 永不触发、GIVE_UP 不可达。
 * 用真实 FailoverEngine 断言：重试次数不同时判定结果不同，证明真实计数被传入。
 */
class FailoverRetryTest {

    private val error = FailoverError("network", FailoverReason.NETWORK_TIMEOUT)

    @Test
    fun `重试次数会真实传给 decide 并触发放弃`() {
        val engine = FailoverEngine(FailoverConfig(maxRetries = 2))

        val atOne = decideFailoverWithRetry(engine, error, retryCount = 1)
        assertEquals(
            "未到上限时应继续重试（若计数被写死为 0 则永远是同一分支）",
            FailoverAction.RETRY_SAME,
            atOne.action
        )

        val atTwo = decideFailoverWithRetry(engine, error, retryCount = 2)
        assertEquals(
            "达到 maxRetries 必须放弃；只有真实计数传进来才可能走到这里",
            FailoverAction.GIVE_UP,
            atTwo.action
        )
    }

    @Test
    fun `上限内不同重试次数得到不同退避判定`() {
        val engine = FailoverEngine(FailoverConfig(maxRetries = 5))
        val first = decideFailoverWithRetry(engine, error, retryCount = 0)
        val later = decideFailoverWithRetry(engine, error, retryCount = 3)

        assertEquals(FailoverAction.RETRY_SAME, first.action)
        assertEquals(FailoverAction.RETRY_SAME, later.action)
        assertEquals(
            "重试次数应参与退避计算",
            true,
            later.retryDelayMs >= first.retryDelayMs
        )
    }
}
