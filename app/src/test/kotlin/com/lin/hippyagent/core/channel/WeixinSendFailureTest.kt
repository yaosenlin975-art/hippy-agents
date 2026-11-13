package com.lin.hippyagent.core.channel

import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * M42 回归（卡 68d4668a）：微信平台返回 ret != 0 时 sendMessage 必须返回 failure
 * 并携带 ret/errcode，不能静默成功；ret=0 时正常成功。
 */
class WeixinSendFailureTest {

    /** ILinkClient 由 connect() 内部创建，测试经反射注入 mock。 */
    private fun channelWith(client: ILinkClient?): WeixinChannel {
        val channel = WeixinChannel(botToken = "test-token")
        WeixinChannel::class.java.getDeclaredField("ilinkClient").apply {
            isAccessible = true
            set(channel, client)
        }
        return channel
    }

    private fun outgoing() = ChannelMessage(
        content = "hi",
        metadata = mapOf(
            "weixin_from_user_id" to "u1",
            "weixin_context_token" to "ctx"
        )
    )

    @Test
    fun `ret=1001 时 sendMessage 返回 failure 且消息含错误码`() = runBlocking {
        val client = mockk<ILinkClient>()
        coEvery { client.sendText("u1", "hi", "ctx") } returns
            JSONObject().put("ret", 1001).put("errcode", 40001)

        val result = channelWith(client).sendMessage(outgoing())

        assertTrue("ret!=0 必须返回 failure，实际 isSuccess=${result.isSuccess}", result.isFailure)
        val text = result.exceptionOrNull()?.message ?: ""
        assertTrue("异常消息须含 ret=1001，实际: $text", text.contains("ret=1001"))
        assertTrue("异常消息须含 errcode=40001，实际: $text", text.contains("errcode=40001"))
    }

    @Test
    fun `ret=0 时 sendMessage 返回 success`() = runBlocking {
        val client = mockk<ILinkClient>()
        coEvery { client.sendText("u1", "hi", "ctx") } returns JSONObject().put("ret", 0)

        val result = channelWith(client).sendMessage(outgoing())

        assertTrue("ret=0 必须返回 success，实际 failure=${result.exceptionOrNull()}", result.isSuccess)
    }

    @Test
    fun `未连接时 sendMessage 返回 failure`() = runBlocking {
        val result = channelWith(null).sendMessage(outgoing())
        assertTrue(result.isFailure)
    }
}
