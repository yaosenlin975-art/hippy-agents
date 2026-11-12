package com.lin.hippyagent.core.channel.qr

import com.lin.hippyagent.core.channel.ChannelConfigStore
import com.lin.hippyagent.core.storage.SecureStorage
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * M33 回归（卡 07580f7c）：取消二维码登录后必须停止轮询，不能继续空转。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class QrAuthManagerCancelTest {

    @Test
    fun `cancel 后 pollStatus 次数冻结`() = runTest {
        var polls = 0
        val provider = object : QrAuthProvider {
            override val channelId: String = "fake"
            override suspend fun fetchQrcode(): Pair<String, String> = "img" to "text"
            override suspend fun pollStatus(qrcodeText: String): QrPollResult {
                polls++
                return QrPollResult.Waiting
            }
        }
        val manager = QrAuthManager(
            provider = provider,
            secureStorage = mockk<SecureStorage>(relaxed = true),
            configStore = ChannelConfigStore(),
            agentId = "a1"
        )

        manager.startQrLogin(this)
        advanceTimeBy(5_000)
        runCurrent()
        val beforeCancel = polls
        assertTrue("取消前应已发生至少 2 次轮询，实际 $beforeCancel", beforeCancel >= 2)

        manager.cancel()
        advanceTimeBy(30_000)
        runCurrent()

        assertEquals("cancel 后 pollStatus 次数必须冻结", beforeCancel, polls)
        assertEquals(QrAuthState.Idle, manager.state.value)
    }
}
