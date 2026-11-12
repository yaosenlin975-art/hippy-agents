package com.lin.hippyagent.core.model.routing

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RoutingLlmTaskRouterTest {

    private fun router(
        client: FakeModelClient,
        enabled: Boolean = true
    ) = LlmTaskRouter(
        modelClient = client,
        config = LlmTaskRouter.LlmTaskRouterConfig(
            enabled = enabled,
            routerModelName = "router-small"
        )
    )

    @Test
    fun `开关关闭时直接返回 CLOUD 且不调用模型`() = runTest {
        val client = FakeModelClient()
        val decision = router(client, enabled = false).route("能处理吗", hasTools = false)

        assertEquals(RouteTarget.CLOUD, decision.target)
        assertEquals("ROUTER_DISABLED", decision.reason)
        assertTrue(client.requests.isEmpty())
    }

    @Test
    fun `模型回 ONDEVICE 时判为端侧`() = runTest {
        val decision = router(FakeModelClient { FakeModelClient.reply("ondevice") })
            .route("今天天气如何", hasTools = false)

        assertEquals(RouteTarget.ONDEVICE, decision.target)
        assertEquals(0.8f, decision.confidence)
        assertEquals("LLM_ROUTER_ONDEVICE", decision.reason)
    }

    @Test
    fun `模型回 CLOUD 时判为云端`() = runTest {
        val decision = router(FakeModelClient { FakeModelClient.reply("CLOUD") })
            .route("重构这个模块", hasTools = true)

        assertEquals(RouteTarget.CLOUD, decision.target)
        assertEquals(0.8f, decision.confidence)
        assertEquals("LLM_ROUTER_CLOUD", decision.reason)
    }

    @Test
    fun `无法解析的回答安全落到 CLOUD`() = runTest {
        val decision = router(FakeModelClient { FakeModelClient.reply("让我想想") })
            .route("随便聊聊", hasTools = false)

        assertEquals(RouteTarget.CLOUD, decision.target)
        assertEquals(0.5f, decision.confidence)
        assertEquals("LLM_ROUTER_UNPARSEABLE", decision.reason)
    }

    @Test
    fun `调用异常时安全落到 CLOUD`() = runTest {
        val decision = router(FakeModelClient { throw RuntimeException("boom") })
            .route("随便聊聊", hasTools = false)

        assertEquals(RouteTarget.CLOUD, decision.target)
        assertEquals(0.3f, decision.confidence)
        assertTrue(decision.reason.startsWith("ROUTER_FAILED"))
    }

    @Test
    fun `请求参数与提示词组装符合约定`() = runTest {
        val client = FakeModelClient { FakeModelClient.reply("CLOUD") }
        val longMessage = "长".repeat(800)
        router(client).route(longMessage, hasTools = true)

        val request = client.requests.single()
        assertEquals("router-small", request.model)
        assertEquals(0.1f, request.temperature)
        assertEquals(100, request.maxTokens)
        assertEquals(2, request.messages.size)
        assertEquals("system", request.messages[0].role)

        val userPrompt = request.messages[1].content
        assertTrue(userPrompt.contains("可用工具：是"))
        assertTrue(userPrompt.contains("长".repeat(500)))
        // 只截取前 500 字，不把整条长消息塞进提示词
        assertTrue(!userPrompt.contains("长".repeat(501)))
    }
}
