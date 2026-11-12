package com.lin.hippyagent.core.model.routing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RoutingModelRouterTest {

    private val config = RoutingConfig(
        lightModel = "lite",
        heavyModel = "pro",
        fallbackModel = "fb"
    )

    private fun registry(vararg available: String) = object : ProviderRegistry {
        override fun isModelAvailable(modelId: String): Boolean = modelId in available
    }

    @Test
    fun `简单消息走 light 模型`() {
        val decision = ModelRouter().selectModel("你好", config)
        assertEquals("lite", decision.selectedModel)
        assertTrue(decision.usedLightModel)
        assertFalse(decision.usedFallback)
    }

    @Test
    fun `复杂消息走 heavy 模型`() {
        val heavyMessage = "```a```\n```b```\n```c```"
        val decision = ModelRouter().selectModel(heavyMessage, config)
        assertEquals("pro", decision.selectedModel)
        assertFalse(decision.usedLightModel)
        assertTrue(decision.reasons.any { it.contains("代码块数量多") })
    }

    @Test
    fun `主模型不可用时降级到 fallback`() {
        val decision = ModelRouter(providerRegistry = registry("fb")).selectModel("你好", config)
        assertEquals("fb", decision.selectedModel)
        assertTrue(decision.usedFallback)
        assertTrue(decision.reasons.any { it.contains("fallback") })
    }

    @Test
    fun `主模型不可用且 fallback 也不可用时仍返回主模型`() {
        val decision = ModelRouter(providerRegistry = registry()).selectModel("你好", config)
        assertEquals("lite", decision.selectedModel)
        assertFalse(decision.usedFallback)
    }

    @Test
    fun `主模型不可用且未配置 fallback 时不降级`() {
        val noFallback = config.copy(fallbackModel = null)
        val decision = ModelRouter(providerRegistry = registry()).selectModel("你好", noFallback)
        assertEquals("lite", decision.selectedModel)
        assertFalse(decision.usedFallback)
    }

    @Test
    fun `主模型可用时不触发降级`() {
        val decision = ModelRouter(providerRegistry = registry("lite", "pro", "fb")).selectModel("你好", config)
        assertEquals("lite", decision.selectedModel)
        assertFalse(decision.usedFallback)
    }

    @Test
    fun `无 providerRegistry 时直接选主模型`() {
        val decision = ModelRouter(providerRegistry = null).selectModel("你好", config)
        assertEquals("lite", decision.selectedModel)
        assertFalse(decision.usedFallback)
    }
}
